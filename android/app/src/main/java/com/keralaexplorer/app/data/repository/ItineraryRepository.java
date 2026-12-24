package com.keralaexplorer.app.data.repository;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.keralaexplorer.app.data.auth.TokenStore;
import com.keralaexplorer.app.data.model.GenerateItineraryRequest;
import com.keralaexplorer.app.data.model.ItineraryPageResponse;
import com.keralaexplorer.app.data.model.ItineraryResponse;
import com.keralaexplorer.app.data.model.ScheduleUpdateRequest;
import com.keralaexplorer.app.data.model.TitleUpdateRequest;
import com.keralaexplorer.app.data.network.ApiErrors;
import com.keralaexplorer.app.data.network.ItineraryApi;
import com.keralaexplorer.app.data.result.ApiResult;
import com.keralaexplorer.app.data.result.AppError;

import okhttp3.MediaType;
import okhttp3.RequestBody;
import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
import retrofit2.Retrofit;

/**
 * The signed-in user's itineraries (FR-050 – FR-067; TECHNICAL_DESIGN §C9). Uses the
 * authenticated client, so an expired access token is refreshed once; a session that cannot be
 * refreshed is {@link AppError.Kind#SESSION_EXPIRED}. Another user's itinerary is
 * {@link AppError.Kind#ITINERARY_NOT_FOUND}, exactly like a deleted one (AC-028). A stale
 * schedule edit is {@link AppError.Kind#VERSION_CONFLICT} and changes nothing (AC-027); the
 * repository never retries it.
 */
public final class ItineraryRepository {

    /** Itineraries per page of {@code GET /itineraries} (default page size, §C2.3). */
    public static final int PAGE_SIZE = 20;

    private static final int HTTP_UNAUTHORIZED = 401;
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    /** Keeps {@code null} values: a {@code null} visit override clears it (§C9.6). */
    private static final Gson SCHEDULE_GSON = new GsonBuilder().serializeNulls().create();

    @NonNull
    private final ItineraryApi api;
    @NonNull
    private final TokenStore tokenStore;

    public ItineraryRepository(@NonNull Retrofit authenticatedRetrofit,
                               @NonNull TokenStore tokenStore) {
        this.api = authenticatedRetrofit.create(ItineraryApi.class);
        this.tokenStore = tokenStore;
    }

    /** True when tokens are stored; itineraries exist only for signed-in users. */
    public boolean hasSession() {
        return tokenStore.read() != null;
    }

    /** {@code POST /itineraries/generate}; the result is the saved itinerary (FR-055). */
    @NonNull
    public Call<ResponseBody> generate(@NonNull GenerateItineraryRequest request,
                                       @NonNull ApiResult.Callback<ItineraryResponse> callback) {
        return enqueue(api.generate(request), ItineraryResponse.class, callback);
    }

    /** {@code GET /itineraries}, newest first. */
    @NonNull
    public Call<ResponseBody> list(int page,
                                   @NonNull ApiResult.Callback<ItineraryPageResponse> callback) {
        return enqueue(api.list(page, PAGE_SIZE), ItineraryPageResponse.class, callback);
    }

    /** {@code GET /itineraries/{id}}. */
    @NonNull
    public Call<ResponseBody> get(long id,
                                  @NonNull ApiResult.Callback<ItineraryResponse> callback) {
        return enqueue(api.get(id), ItineraryResponse.class, callback);
    }

    /** {@code PATCH /itineraries/{id}}: renames; the version does not change. */
    @NonNull
    public Call<ResponseBody> rename(long id, @NonNull String title,
                                     @NonNull ApiResult.Callback<ItineraryResponse> callback) {
        return enqueue(api.rename(id, new TitleUpdateRequest(title)), ItineraryResponse.class,
                callback);
    }

    /** {@code PUT /itineraries/{id}/schedule}: the server re-times the submitted layout. */
    @NonNull
    public Call<ResponseBody> saveSchedule(long id, @NonNull ScheduleUpdateRequest request,
                                           @NonNull ApiResult.Callback<ItineraryResponse> callback) {
        RequestBody body = RequestBody.create(scheduleJson(request), JSON);
        return enqueue(api.putSchedule(id, body), ItineraryResponse.class, callback);
    }

    /** {@code DELETE /itineraries/{id}}; success has no body. */
    @NonNull
    public Call<ResponseBody> delete(long id, @NonNull ApiResult.Callback<Boolean> callback) {
        Call<ResponseBody> call = api.delete(id);
        call.enqueue(new JsonCallback<>(callback, body -> {
            if (body != null) {
                body.close();
            }
            return Boolean.TRUE;
        }));
        return call;
    }

    /** The {@code PUT /schedule} body, with explicit {@code null} overrides kept. */
    @NonNull
    static String scheduleJson(@NonNull ScheduleUpdateRequest request) {
        return SCHEDULE_GSON.toJson(request);
    }

    @NonNull
    private <T> Call<ResponseBody> enqueue(@NonNull Call<ResponseBody> call, @NonNull Class<T> type,
                                           @NonNull ApiResult.Callback<T> callback) {
        call.enqueue(new JsonCallback<>(callback, body -> {
            T value = ApiErrors.parseBody(body, type);
            return isValid(value) ? value : null;
        }));
        return call;
    }

    private static boolean isValid(@Nullable Object value) {
        if (value instanceof ItineraryResponse) {
            return ((ItineraryResponse) value).isUsable();
        }
        if (value instanceof ItineraryPageResponse) {
            return ((ItineraryPageResponse) value).isValid();
        }
        return value != null;
    }

    /** Parses a successful body; returns {@code null} when it does not match the contract. */
    private interface Parser<T> {
        @Nullable
        T parse(@Nullable ResponseBody body);
    }

    private final class JsonCallback<T> implements Callback<ResponseBody> {

        @NonNull
        private final ApiResult.Callback<T> callback;
        @NonNull
        private final Parser<T> parser;

        JsonCallback(@NonNull ApiResult.Callback<T> callback, @NonNull Parser<T> parser) {
            this.callback = callback;
            this.parser = parser;
        }

        @Override
        public void onResponse(@NonNull Call<ResponseBody> call,
                               @NonNull Response<ResponseBody> response) {
            if (call.isCanceled()) {
                return;
            }
            if (response.isSuccessful()) {
                T value = parser.parse(response.body());
                callback.onResult(value != null ? ApiResult.success(value)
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
