package com.keralaexplorer.app.data.repository;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import com.keralaexplorer.app.data.model.HealthResponse;
import com.keralaexplorer.app.data.network.HealthApi;

import java.io.IOException;

import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.Response;
import retrofit2.Retrofit;

/** Checks backend health and maps the outcome to a {@link HealthResult}. */
public final class HealthRepository {

    /** Receives exactly one result per call that was not cancelled. */
    public interface ResultCallback {
        void onResult(@NonNull HealthResult result);
    }

    private static final int HTTP_OK = 200;
    private static final int HTTP_SERVICE_UNAVAILABLE = 503;

    private final HealthApi api;
    private final Gson gson = new Gson();

    public HealthRepository(@NonNull Retrofit retrofit) {
        this.api = retrofit.create(HealthApi.class);
    }

    /**
     * Starts an asynchronous health check. Returns the call so the caller can cancel it;
     * a cancelled call delivers no result.
     */
    @NonNull
    public Call<ResponseBody> checkHealth(@NonNull ResultCallback callback) {
        Call<ResponseBody> call = api.getHealth();
        call.enqueue(new retrofit2.Callback<ResponseBody>() {
            @Override
            public void onResponse(@NonNull Call<ResponseBody> call,
                                   @NonNull Response<ResponseBody> response) {
                if (!call.isCanceled()) {
                    callback.onResult(map(response));
                }
            }

            @Override
            public void onFailure(@NonNull Call<ResponseBody> call, @NonNull Throwable t) {
                if (call.isCanceled()) {
                    return;
                }
                // No HTTP response at all: refused, timed out, DNS failure, connection reset.
                callback.onResult(t instanceof IOException
                        ? HealthResult.unreachable()
                        : HealthResult.unexpectedResponse(0));
            }
        });
        return call;
    }

    @NonNull
    private HealthResult map(@NonNull Response<ResponseBody> response) {
        int code = response.code();
        HealthResponse body = parse(response.isSuccessful() ? response.body() : response.errorBody());
        if (body != null) {
            if (code == HTTP_OK
                    && HealthResponse.STATUS_OK.equals(body.getStatus())
                    && HealthResponse.STATUS_OK.equals(body.getDatabase())) {
                return HealthResult.healthy(body.getVersion());
            }
            if (code == HTTP_SERVICE_UNAVAILABLE
                    && HealthResponse.STATUS_UNAVAILABLE.equals(body.getStatus())) {
                return HealthResult.databaseUnavailable(body.getVersion());
            }
        }
        return HealthResult.unexpectedResponse(code);
    }

    @Nullable
    private HealthResponse parse(@Nullable ResponseBody responseBody) {
        if (responseBody == null) {
            return null;
        }
        try (ResponseBody closeable = responseBody) {
            return gson.fromJson(closeable.string(), HealthResponse.class);
        } catch (IOException | JsonParseException e) {
            return null;
        }
    }
}
