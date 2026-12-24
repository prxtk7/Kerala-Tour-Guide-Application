package com.keralaexplorer.app.data.network;

import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.http.GET;

/** {@code GET /api/v1/health} (TECHNICAL_DESIGN §C3). */
public interface HealthApi {

    /**
     * Returns the raw body: the endpoint sends the same JSON shape with {@code 200} and
     * {@code 503} (it is exempt from the error envelope), so both are parsed by the caller.
     */
    @GET("health")
    Call<ResponseBody> getHealth();
}
