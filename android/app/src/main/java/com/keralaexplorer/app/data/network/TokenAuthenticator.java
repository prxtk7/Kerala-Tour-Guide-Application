package com.keralaexplorer.app.data.network;

import androidx.annotation.GuardedBy;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.keralaexplorer.app.data.auth.StoredTokens;
import com.keralaexplorer.app.data.auth.TokenStore;
import com.keralaexplorer.app.data.model.RefreshResponse;
import com.keralaexplorer.app.data.model.RefreshTokenRequest;
import com.keralaexplorer.app.data.model.TokenResponse;
import com.keralaexplorer.app.data.result.AppError;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

import okhttp3.Authenticator;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.Route;

/**
 * Single-flight access-token renewal (TECHNICAL_DESIGN §A4, §A5.1, §C2.2; DEVELOPMENT_PLAN Q-21).
 *
 * <p>OkHttp calls {@link #authenticate} when a protected request gets {@code 401}. Inside one
 * lock the authenticator first checks whether the stored access token changed since the failed
 * request was sent (another request already refreshed) and, if so, retries with it; otherwise it
 * sends one {@code POST /auth/refresh} through a separate client that has no authenticator.
 *
 * <p>Outcomes:
 * <ul>
 *   <li>{@code 200}: new tokens are stored and the original request is retried once.</li>
 *   <li>{@code 401 REFRESH_TOKEN_INVALID}: unrecoverable; tokens are cleared and the call fails
 *       with {@link AppError.Kind#SESSION_EXPIRED}, so the app routes to login.</li>
 *   <li>Network failure, {@code 429}, {@code 503}, other {@code 5xx}, or any unexpected or
 *       unparseable response: tokens are kept and the call fails with a recoverable error
 *       (unreachable, rate-limited, service busy/unavailable, or unexpected).</li>
 * </ul>
 *
 * <p>Loop prevention: a refresh is never retried automatically; a request that was already
 * retried by this authenticator is not retried again; a refresh that failed after a waiting
 * request was sent counts as that request's attempt; and after {@code 429} no refresh is sent
 * until {@code Retry-After} has elapsed.
 */
public final class TokenAuthenticator implements Authenticator {

    /** A missing or invalid {@code Retry-After} on {@code 429} blocks refresh for this long. */
    static final long MIN_RATE_LIMIT_BLOCK_SECONDS = 1;

    @NonNull
    private final TokenStore tokenStore;
    @NonNull
    private final AuthApi refreshApi;
    /** Monotonic milliseconds, used for the {@code Retry-After} window. */
    @NonNull
    private final LongSupplier monotonicMillis;
    /** Wall-clock milliseconds, comparable with {@link Response#sentRequestAtMillis()}. */
    @NonNull
    private final LongSupplier wallClockMillis;

    private final Object lock = new Object();

    @GuardedBy("lock")
    private long refreshBlockedUntilMonotonicMillis;
    @GuardedBy("lock")
    @Nullable
    private AppError lastFailure;
    @GuardedBy("lock")
    private long lastFailureWallMillis = Long.MIN_VALUE;

    public TokenAuthenticator(@NonNull TokenStore tokenStore, @NonNull AuthApi refreshApi) {
        this(tokenStore, refreshApi,
                () -> TimeUnit.NANOSECONDS.toMillis(System.nanoTime()),
                System::currentTimeMillis);
    }

    TokenAuthenticator(@NonNull TokenStore tokenStore, @NonNull AuthApi refreshApi,
                       @NonNull LongSupplier monotonicMillis,
                       @NonNull LongSupplier wallClockMillis) {
        this.tokenStore = tokenStore;
        this.refreshApi = refreshApi;
        this.monotonicMillis = monotonicMillis;
        this.wallClockMillis = wallClockMillis;
    }

    @Nullable
    @Override
    public Request authenticate(@Nullable Route route, @NonNull Response response)
            throws IOException {
        Request failed = response.request();
        String sentAccessToken = bearerToken(failed);
        if (sentAccessToken == null) {
            // Not an authenticated request (e.g. no session): nothing to refresh.
            return null;
        }
        if (response.priorResponse() != null) {
            // Already retried once by this authenticator: each original request triggers at
            // most one refresh attempt, so the 401 goes back to the caller.
            return null;
        }
        try {
            return authenticateLocked(failed, sentAccessToken, response.sentRequestAtMillis());
        } catch (TokenRefreshException e) {
            // The call fails with this exception; release the 401 response's connection.
            response.close();
            throw e;
        }
    }

    @Nullable
    private Request authenticateLocked(@NonNull Request failed, @NonNull String sentAccessToken,
                                       long sentRequestAtMillis) throws IOException {
        synchronized (lock) {
            StoredTokens current = tokenStore.read();
            if (current == null) {
                throw new TokenRefreshException(AppError.sessionExpired(), null);
            }
            if (!current.getAccessToken().equals(sentAccessToken)) {
                // Another request refreshed while this one was in flight or waiting.
                return withAccessToken(failed, current.getAccessToken());
            }
            if (lastFailure != null && lastFailureWallMillis >= sentRequestAtMillis) {
                // A refresh failed after this request was sent: that was this request's attempt.
                throw new TokenRefreshException(lastFailure, null);
            }
            long now = monotonicMillis.getAsLong();
            if (now < refreshBlockedUntilMonotonicMillis) {
                long remainingSeconds = Math.max(1,
                        TimeUnit.MILLISECONDS.toSeconds(refreshBlockedUntilMonotonicMillis - now + 999));
                throw new TokenRefreshException(AppError.withRetryAfter(
                        AppError.Kind.RATE_LIMITED, 429, remainingSeconds), null);
            }
            return refreshAndRetry(failed, current);
        }
    }

    @GuardedBy("lock")
    @NonNull
    private Request refreshAndRetry(@NonNull Request failed, @NonNull StoredTokens current)
            throws IOException {
        retrofit2.Response<okhttp3.ResponseBody> refreshResponse;
        try {
            refreshResponse = refreshApi.refresh(
                    new RefreshTokenRequest(current.getRefreshToken())).execute();
        } catch (IOException e) {
            // Transient network failure: keep the tokens; the caller may retry later.
            throw fail(AppError.unreachable(), e);
        } catch (RuntimeException e) {
            throw fail(AppError.unexpected(0), e);
        }

        if (refreshResponse.isSuccessful()) {
            RefreshResponse body = ApiErrors.parseBody(refreshResponse.body(), RefreshResponse.class);
            TokenResponse tokens = body != null ? body.getTokens() : null;
            if (tokens == null || !tokens.isComplete()) {
                throw fail(AppError.unexpected(refreshResponse.code()), null);
            }
            StoredTokens renewed = new StoredTokens(tokens.getAccessToken(), tokens.getRefreshToken());
            tokenStore.save(renewed);
            lastFailure = null;
            return withAccessToken(failed, renewed.getAccessToken());
        }

        AppError error = ApiErrors.fromResponse(refreshResponse.code(), refreshResponse.headers(),
                refreshResponse.errorBody());
        switch (error.getKind()) {
            case SESSION_EXPIRED:
                // 401 REFRESH_TOKEN_INVALID: the only refresh outcome that ends the session.
                tokenStore.clear();
                throw fail(error, null);
            case RATE_LIMITED:
                long blockSeconds = Math.max(MIN_RATE_LIMIT_BLOCK_SECONDS, error.getRetryAfterSeconds());
                refreshBlockedUntilMonotonicMillis =
                        monotonicMillis.getAsLong() + TimeUnit.SECONDS.toMillis(blockSeconds);
                throw fail(AppError.withRetryAfter(AppError.Kind.RATE_LIMITED,
                        refreshResponse.code(), blockSeconds), null);
            case SERVICE_BUSY:
            case SERVICE_UNAVAILABLE:
                throw fail(error, null);
            default:
                // Other 4xx/5xx or an unrecognised code: keep the tokens.
                throw fail(AppError.unexpected(refreshResponse.code()), null);
        }
    }

    @GuardedBy("lock")
    @NonNull
    private TokenRefreshException fail(@NonNull AppError error, @Nullable Throwable cause) {
        lastFailure = error;
        lastFailureWallMillis = wallClockMillis.getAsLong();
        return new TokenRefreshException(error, cause);
    }

    @Nullable
    static String bearerToken(@NonNull Request request) {
        String header = request.header(AuthInterceptor.HEADER_AUTHORIZATION);
        if (header == null || !header.startsWith(AuthInterceptor.BEARER_PREFIX)) {
            return null;
        }
        String token = header.substring(AuthInterceptor.BEARER_PREFIX.length());
        return token.isEmpty() ? null : token;
    }

    @NonNull
    private static Request withAccessToken(@NonNull Request request, @NonNull String accessToken) {
        return request.newBuilder()
                .header(AuthInterceptor.HEADER_AUTHORIZATION,
                        AuthInterceptor.BEARER_PREFIX + accessToken)
                .build();
    }
}
