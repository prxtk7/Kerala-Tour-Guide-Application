package com.keralaexplorer.app.data.network;

import androidx.annotation.NonNull;

import com.keralaexplorer.app.data.auth.StoredTokens;
import com.keralaexplorer.app.data.auth.TokenStore;

import java.io.IOException;

import okhttp3.HttpUrl;
import okhttp3.Interceptor;
import okhttp3.Request;
import okhttp3.Response;

/**
 * Adds {@code Authorization: Bearer <access token>} to protected calls (TECHNICAL_DESIGN §C2.2).
 * {@code /auth/*} calls never carry it: they authenticate with credentials or a refresh token.
 */
public final class AuthInterceptor implements Interceptor {

    static final String HEADER_AUTHORIZATION = "Authorization";
    static final String BEARER_PREFIX = "Bearer ";

    @NonNull
    private final TokenStore tokenStore;

    public AuthInterceptor(@NonNull TokenStore tokenStore) {
        this.tokenStore = tokenStore;
    }

    @NonNull
    @Override
    public Response intercept(@NonNull Chain chain) throws IOException {
        Request request = chain.request();
        if (isAuthEndpoint(request.url()) || request.header(HEADER_AUTHORIZATION) != null) {
            return chain.proceed(request);
        }
        StoredTokens tokens = tokenStore.read();
        if (tokens == null) {
            return chain.proceed(request);
        }
        return chain.proceed(request.newBuilder()
                .header(HEADER_AUTHORIZATION, BEARER_PREFIX + tokens.getAccessToken())
                .build());
    }

    /** True for {@code …/auth/…} paths (register, login, refresh, logout). */
    static boolean isAuthEndpoint(@NonNull HttpUrl url) {
        return url.pathSegments().contains("auth");
    }
}
