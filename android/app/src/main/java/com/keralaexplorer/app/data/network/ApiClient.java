package com.keralaexplorer.app.data.network;

import androidx.annotation.NonNull;

import com.keralaexplorer.app.BuildConfig;
import com.keralaexplorer.app.data.auth.TokenStore;

import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

/**
 * Builds the Retrofit instances used to call the Kerala Explorer API.
 *
 * <p>The base URL comes from {@link BuildConfig#API_BASE_URL}, which is set per build type
 * (TECHNICAL_DESIGN §A4.1).
 */
public final class ApiClient {

    private static final long CONNECT_TIMEOUT_SECONDS = 5;
    private static final long READ_TIMEOUT_SECONDS = 10;
    private static final long WRITE_TIMEOUT_SECONDS = 10;
    private static final long CALL_TIMEOUT_SECONDS = 15;
    /**
     * Protected calls may wait for another request's refresh and then run the refresh and the
     * retry themselves, so they get a longer overall budget.
     */
    private static final long AUTHENTICATED_CALL_TIMEOUT_SECONDS = 45;

    private static volatile Retrofit instance;

    private ApiClient() {
    }

    /** Returns the shared Retrofit instance for {@link BuildConfig#API_BASE_URL}. */
    @NonNull
    public static Retrofit getRetrofit() {
        Retrofit result = instance;
        if (result == null) {
            synchronized (ApiClient.class) {
                result = instance;
                if (result == null) {
                    result = create(BuildConfig.API_BASE_URL);
                    instance = result;
                }
            }
        }
        return result;
    }

    /** An OkHttp builder with the app's timeouts. */
    @NonNull
    public static OkHttpClient.Builder newClientBuilder() {
        return new OkHttpClient.Builder()
                .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    /** Creates a Retrofit instance for {@code baseUrl}, which must end with {@code /}. */
    @NonNull
    public static Retrofit create(@NonNull String baseUrl) {
        return create(baseUrl, newClientBuilder().build());
    }

    /** Creates a Retrofit instance for {@code baseUrl} that uses {@code client}. */
    @NonNull
    public static Retrofit create(@NonNull String baseUrl, @NonNull OkHttpClient client) {
        return new Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(client)
                .addConverterFactory(GsonConverterFactory.create())
                .build();
    }

    /**
     * Client for {@code /auth/*}: no bearer token, no authenticator, and no silent retry on
     * connection failure, because a repeated refresh would present an already-rotated token
     * and revoke the session (TECHNICAL_DESIGN §C4.5).
     */
    @NonNull
    public static OkHttpClient authEndpointClient(@NonNull OkHttpClient base) {
        return base.newBuilder()
                .retryOnConnectionFailure(false)
                .build();
    }

    /**
     * Creates the Retrofit instance for protected endpoints: {@link AuthInterceptor} adds the
     * bearer token and {@link TokenAuthenticator} renews it through {@code authClient}, which
     * must be a client without an authenticator (see {@link #authEndpointClient}).
     */
    @NonNull
    public static Retrofit createAuthenticated(@NonNull String baseUrl,
                                               @NonNull OkHttpClient authClient,
                                               @NonNull TokenStore tokenStore) {
        AuthApi refreshApi = create(baseUrl, authClient).create(AuthApi.class);
        OkHttpClient client = authClient.newBuilder()
                .retryOnConnectionFailure(true)
                .callTimeout(AUTHENTICATED_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .addInterceptor(new AuthInterceptor(tokenStore))
                .authenticator(new TokenAuthenticator(tokenStore, refreshApi))
                .build();
        return create(baseUrl, client);
    }
}
