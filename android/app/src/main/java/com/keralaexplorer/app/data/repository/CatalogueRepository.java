package com.keralaexplorer.app.data.repository;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.reflect.TypeToken;
import com.keralaexplorer.app.data.model.CategoryResponse;
import com.keralaexplorer.app.data.model.CodeName;
import com.keralaexplorer.app.data.model.DestinationDetailResponse;
import com.keralaexplorer.app.data.model.DestinationPageResponse;
import com.keralaexplorer.app.data.model.DestinationMarker;
import com.keralaexplorer.app.data.model.DestinationSummaryResponse;
import com.keralaexplorer.app.data.model.MarkersResponse;
import com.keralaexplorer.app.data.network.ApiErrors;
import com.keralaexplorer.app.data.network.CatalogueApi;
import com.keralaexplorer.app.data.result.ApiResult;
import com.keralaexplorer.app.data.result.AppError;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
import retrofit2.Retrofit;

/**
 * Destination catalogue (FR-020 – FR-023, FR-025; TECHNICAL_DESIGN §C6, §C7). Public endpoints:
 * the Retrofit instance must not add a bearer token. Guests and signed-in users use it alike.
 */
public final class CatalogueRepository {

    /** Default page size of {@code GET /destinations} (§C2.3). */
    public static final int PAGE_SIZE = 20;

    private static final Type CODE_NAME_LIST = new TypeToken<List<CodeName>>() { }.getType();
    private static final Type CATEGORY_LIST = new TypeToken<List<CategoryResponse>>() { }.getType();

    @NonNull
    private final CatalogueApi api;

    public CatalogueRepository(@NonNull Retrofit publicRetrofit) {
        this.api = publicRetrofit.create(CatalogueApi.class);
    }

    /** {@code GET /destinations} for one page of {@code query}. */
    @NonNull
    public Call<ResponseBody> getDestinations(@NonNull DestinationQuery query, int page,
                                              @NonNull ApiResult.Callback<DestinationPageResponse> callback) {
        Call<ResponseBody> call = api.getDestinations(query.getText(),
                listOf(query.getDistrictCode()), nullIfEmpty(query.categoryValues()), page,
                PAGE_SIZE);
        call.enqueue(new JsonCallback<>(callback, body -> {
            DestinationPageResponse result = ApiErrors.parseBody(body, DestinationPageResponse.class);
            if (result == null || !result.isValid()) {
                return null;
            }
            for (DestinationSummaryResponse item : result.getItems()) {
                if (item == null || !item.isUsable()) {
                    return null;
                }
            }
            return result;
        }));
        return call;
    }

    /** {@code GET /destinations/{id}}; unknown ID → {@link AppError.Kind#NOT_FOUND}. */
    @NonNull
    public Call<ResponseBody> getDestination(long id,
                                             @NonNull ApiResult.Callback<DestinationDetailResponse> callback) {
        Call<ResponseBody> call = api.getDestination(id);
        call.enqueue(new JsonCallback<>(callback, body -> {
            DestinationDetailResponse result =
                    ApiErrors.parseBody(body, DestinationDetailResponse.class);
            return result != null && result.isUsable() ? result : null;
        }));
        return call;
    }

    /**
     * {@code GET /destinations/markers} for the map (FR-030). Items without an ID, name or valid
     * coordinates are skipped rather than placed at a guessed position.
     */
    @NonNull
    public Call<ResponseBody> getMarkers(@NonNull ApiResult.Callback<List<DestinationMarker>> callback) {
        Call<ResponseBody> call = api.getMarkers();
        call.enqueue(new JsonCallback<>(callback, body -> {
            MarkersResponse response = ApiErrors.parseBody(body, MarkersResponse.class);
            if (response == null || response.getItems() == null) {
                return null;
            }
            List<DestinationMarker> result = new ArrayList<>();
            for (DestinationMarker marker : response.getItems()) {
                if (marker != null && marker.isPlaceable()) {
                    result.add(marker);
                }
            }
            return Collections.unmodifiableList(result);
        }));
        return call;
    }

    /** {@code GET /districts}: the 14 districts (§C6). */
    @NonNull
    public Call<ResponseBody> getDistricts(@NonNull ApiResult.Callback<List<CodeName>> callback) {
        Call<ResponseBody> call = api.getDistricts();
        call.enqueue(new JsonCallback<>(callback, body -> {
            List<CodeName> list = ApiErrors.parseBody(body, CODE_NAME_LIST);
            if (list == null) {
                return null;
            }
            List<CodeName> result = new ArrayList<>();
            for (CodeName item : list) {
                if (item != null && item.isComplete()) {
                    result.add(item);
                }
            }
            return Collections.unmodifiableList(result);
        }));
        return call;
    }

    /** {@code GET /categories}, in display order; empty until a catalogue is imported (§C6). */
    @NonNull
    public Call<ResponseBody> getCategories(@NonNull ApiResult.Callback<List<CodeName>> callback) {
        Call<ResponseBody> call = api.getCategories();
        call.enqueue(new JsonCallback<>(callback, body -> {
            List<CategoryResponse> list = ApiErrors.parseBody(body, CATEGORY_LIST);
            if (list == null) {
                return null;
            }
            List<CodeName> result = new ArrayList<>();
            for (CategoryResponse item : list) {
                CodeName codeName = item == null ? null : new CodeName(item.getCode(), item.getName());
                if (codeName != null && codeName.isComplete()) {
                    result.add(codeName);
                }
            }
            return Collections.unmodifiableList(result);
        }));
        return call;
    }

    @Nullable
    private static List<String> listOf(@Nullable String value) {
        return value == null ? null : Collections.singletonList(value);
    }

    @Nullable
    private static List<String> nullIfEmpty(@NonNull List<String> values) {
        return values.isEmpty() ? null : values;
    }

    /** Parses a body; returns {@code null} when it does not match the contract. */
    private interface Parser<T> {
        @Nullable
        T parse(@Nullable ResponseBody body);
    }

    private static final class JsonCallback<T> implements Callback<ResponseBody> {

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
            if (!response.isSuccessful()) {
                callback.onResult(ApiResult.failure(ApiErrors.fromResponse(
                        response.code(), response.headers(), response.errorBody())));
                return;
            }
            T value = parser.parse(response.body());
            callback.onResult(value != null
                    ? ApiResult.success(value)
                    : ApiResult.failure(AppError.unexpected(response.code())));
        }

        @Override
        public void onFailure(@NonNull Call<ResponseBody> call, @NonNull Throwable t) {
            if (!call.isCanceled()) {
                callback.onResult(ApiResult.failure(ApiErrors.fromFailure(t)));
            }
        }
    }
}
