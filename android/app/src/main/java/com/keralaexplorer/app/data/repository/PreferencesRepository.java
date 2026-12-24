package com.keralaexplorer.app.data.repository;

import androidx.annotation.NonNull;

import com.keralaexplorer.app.data.auth.TokenStore;
import com.keralaexplorer.app.data.model.Preferences;
import com.keralaexplorer.app.data.model.PreferencesRequest;
import com.keralaexplorer.app.data.network.ApiErrors;
import com.keralaexplorer.app.data.network.UserApi;
import com.keralaexplorer.app.data.result.ApiResult;
import com.keralaexplorer.app.data.result.AppError;

import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
import retrofit2.Retrofit;

/**
 * Travel preferences of the signed-in user (FR-010, FR-011, FR-024; TECHNICAL_DESIGN §C5.5,
 * §C5.6). Uses the authenticated client, so an expired access token is refreshed once; a session
 * that cannot be refreshed is {@link AppError.Kind#SESSION_EXPIRED}.
 */
public final class PreferencesRepository {

    private static final int HTTP_UNAUTHORIZED = 401;

    @NonNull
    private final UserApi api;
    @NonNull
    private final TokenStore tokenStore;

    public PreferencesRepository(@NonNull Retrofit authenticatedRetrofit,
                                 @NonNull TokenStore tokenStore) {
        this.api = authenticatedRetrofit.create(UserApi.class);
        this.tokenStore = tokenStore;
    }

    /** True when tokens are stored; preferences exist only for signed-in users. */
    public boolean hasSession() {
        return tokenStore.read() != null;
    }

    /** {@code GET /users/me/preferences}. */
    @NonNull
    public Call<ResponseBody> getPreferences(@NonNull ApiResult.Callback<Preferences> callback) {
        Call<ResponseBody> call = api.getPreferences();
        call.enqueue(new PreferencesCallback(callback));
        return call;
    }

    /** {@code PUT /users/me/preferences}; the result is the stored preferences. */
    @NonNull
    public Call<ResponseBody> savePreferences(@NonNull PreferencesRequest request,
                                              @NonNull ApiResult.Callback<Preferences> callback) {
        Call<ResponseBody> call = api.putPreferences(request);
        call.enqueue(new PreferencesCallback(callback));
        return call;
    }

    private final class PreferencesCallback implements Callback<ResponseBody> {

        @NonNull
        private final ApiResult.Callback<Preferences> callback;

        PreferencesCallback(@NonNull ApiResult.Callback<Preferences> callback) {
            this.callback = callback;
        }

        @Override
        public void onResponse(@NonNull Call<ResponseBody> call,
                               @NonNull Response<ResponseBody> response) {
            if (call.isCanceled()) {
                return;
            }
            if (response.isSuccessful()) {
                Preferences preferences = ApiErrors.parseBody(response.body(), Preferences.class);
                callback.onResult(preferences != null && preferences.isComplete()
                        ? ApiResult.success(preferences)
                        : ApiResult.failure(AppError.unexpected(response.code())));
                return;
            }
            AppError error = ApiErrors.fromResponse(response.code(), response.headers(),
                    response.errorBody());
            if (response.code() == HTTP_UNAUTHORIZED && !hasSession()) {
                // Tokens were cleared (refresh rejected) or never existed: log in again.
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
    }
}
