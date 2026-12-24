package com.keralaexplorer.app.data.repository;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.keralaexplorer.app.data.auth.StoredTokens;
import com.keralaexplorer.app.data.auth.TokenStore;
import com.keralaexplorer.app.data.model.AuthResponse;
import com.keralaexplorer.app.data.model.LoginRequest;
import com.keralaexplorer.app.data.model.RefreshTokenRequest;
import com.keralaexplorer.app.data.model.RegisterRequest;
import com.keralaexplorer.app.data.model.TokenResponse;
import com.keralaexplorer.app.data.model.UserResponse;
import com.keralaexplorer.app.data.network.ApiErrors;
import com.keralaexplorer.app.data.network.AuthApi;
import com.keralaexplorer.app.data.network.UserApi;
import com.keralaexplorer.app.data.result.ApiResult;
import com.keralaexplorer.app.data.result.AppError;

import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
import retrofit2.Retrofit;

/**
 * Registration, login, logout and the current user (FR-001 – FR-005 view part; TECHNICAL_DESIGN
 * §C4, §C5.1). Owns the session tokens in the {@link TokenStore}.
 */
public final class AuthRepository {

    private static final int HTTP_UNAUTHORIZED = 401;

    @NonNull
    private final AuthApi authApi;
    @NonNull
    private final UserApi userApi;
    @NonNull
    private final TokenStore tokenStore;

    /**
     * @param authRetrofit          instance without bearer token or authenticator, for
     *                              {@code /auth/*}
     * @param authenticatedRetrofit instance with {@code AuthInterceptor} and
     *                              {@code TokenAuthenticator}, for protected endpoints
     */
    public AuthRepository(@NonNull Retrofit authRetrofit, @NonNull Retrofit authenticatedRetrofit,
                          @NonNull TokenStore tokenStore) {
        this.authApi = authRetrofit.create(AuthApi.class);
        this.userApi = authenticatedRetrofit.create(UserApi.class);
        this.tokenStore = tokenStore;
    }

    /** True when tokens are stored (they may still turn out to be expired or revoked). */
    public boolean hasSession() {
        return tokenStore.read() != null;
    }

    /** {@code POST /auth/register}; on {@code 201} the new session is stored. */
    @NonNull
    public Call<ResponseBody> register(@NonNull String email, @NonNull String password,
                                       @NonNull String displayName,
                                       @NonNull ApiResult.Callback<UserResponse> callback) {
        Call<ResponseBody> call = authApi.register(new RegisterRequest(email, password, displayName));
        call.enqueue(new SessionCallback(callback));
        return call;
    }

    /** {@code POST /auth/login}; on {@code 200} the new session is stored. */
    @NonNull
    public Call<ResponseBody> login(@NonNull String email, @NonNull String password,
                                    @NonNull ApiResult.Callback<UserResponse> callback) {
        Call<ResponseBody> call = authApi.login(new LoginRequest(email, password));
        call.enqueue(new SessionCallback(callback));
        return call;
    }

    /**
     * {@code GET /users/me} through the authenticated client. {@link AppError.Kind#SESSION_EXPIRED}
     * means the user must log in again.
     */
    @NonNull
    public Call<ResponseBody> getCurrentUser(@NonNull ApiResult.Callback<UserResponse> callback) {
        Call<ResponseBody> call = userApi.getCurrentUser();
        call.enqueue(new Callback<ResponseBody>() {
            @Override
            public void onResponse(@NonNull Call<ResponseBody> call,
                                   @NonNull Response<ResponseBody> response) {
                if (call.isCanceled()) {
                    return;
                }
                if (response.isSuccessful()) {
                    UserResponse user = ApiErrors.parseBody(response.body(), UserResponse.class);
                    callback.onResult(user != null && user.isComplete()
                            ? ApiResult.success(user)
                            : ApiResult.failure(AppError.unexpected(response.code())));
                    return;
                }
                AppError error = ApiErrors.fromResponse(response.code(), response.headers(),
                        response.errorBody());
                if (response.code() == HTTP_UNAUTHORIZED && !hasSession()) {
                    // No tokens at all (never signed in, or cleared): log in again.
                    error = AppError.sessionExpired();
                }
                callback.onResult(ApiResult.failure(error));
            }

            @Override
            public void onFailure(@NonNull Call<ResponseBody> call, @NonNull Throwable t) {
                if (!call.isCanceled()) {
                    callback.onResult(ApiResult.failure(ApiErrors.fromFailure(t)));
                }
            }
        });
        return call;
    }

    /**
     * Ends the session (FR-004). Local tokens are cleared at once, so the user is logged out even
     * if {@code POST /auth/logout} fails; the server call is best effort. {@code onComplete} runs
     * once after the call finishes or fails (immediately when there was no session).
     */
    public void logout(@NonNull Runnable onComplete) {
        StoredTokens tokens = tokenStore.read();
        tokenStore.clear();
        if (tokens == null) {
            onComplete.run();
            return;
        }
        authApi.logout(new RefreshTokenRequest(tokens.getRefreshToken()))
                .enqueue(new Callback<ResponseBody>() {
                    @Override
                    public void onResponse(@NonNull Call<ResponseBody> call,
                                           @NonNull Response<ResponseBody> response) {
                        closeQuietly(response.isSuccessful() ? response.body() : response.errorBody());
                        onComplete.run();
                    }

                    @Override
                    public void onFailure(@NonNull Call<ResponseBody> call, @NonNull Throwable t) {
                        onComplete.run();
                    }
                });
    }

    /** Stores the session from a register or login response and returns its user. */
    private final class SessionCallback implements Callback<ResponseBody> {

        @NonNull
        private final ApiResult.Callback<UserResponse> callback;

        SessionCallback(@NonNull ApiResult.Callback<UserResponse> callback) {
            this.callback = callback;
        }

        @Override
        public void onResponse(@NonNull Call<ResponseBody> call,
                               @NonNull Response<ResponseBody> response) {
            if (call.isCanceled()) {
                return;
            }
            if (!response.isSuccessful()) {
                callback.onResult(ApiResult.failure(ApiErrors.fromResponse(
                        response.code(), response.headers(), response.errorBody())));
                return;
            }
            AuthResponse body = ApiErrors.parseBody(response.body(), AuthResponse.class);
            UserResponse user = body != null ? body.getUser() : null;
            TokenResponse tokens = body != null ? body.getTokens() : null;
            if (user == null || !user.isComplete() || tokens == null || !tokens.isComplete()) {
                callback.onResult(ApiResult.failure(AppError.unexpected(response.code())));
                return;
            }
            // A sign-in always starts a new session, even over stored tokens (account switch).
            tokenStore.clear();
            tokenStore.save(new StoredTokens(tokens.getAccessToken(), tokens.getRefreshToken()));
            callback.onResult(ApiResult.success(user));
        }

        @Override
        public void onFailure(@NonNull Call<ResponseBody> call, @NonNull Throwable t) {
            if (!call.isCanceled()) {
                callback.onResult(ApiResult.failure(ApiErrors.fromFailure(t)));
            }
        }
    }

    private static void closeQuietly(@Nullable ResponseBody body) {
        if (body != null) {
            body.close();
        }
    }
}
