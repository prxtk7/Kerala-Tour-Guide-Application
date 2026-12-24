package com.keralaexplorer.app.data.network;

import com.keralaexplorer.app.data.model.GenerateItineraryRequest;
import com.keralaexplorer.app.data.model.TitleUpdateRequest;

import okhttp3.RequestBody;
import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.DELETE;
import retrofit2.http.GET;
import retrofit2.http.PATCH;
import retrofit2.http.POST;
import retrofit2.http.PUT;
import retrofit2.http.Path;
import retrofit2.http.Query;

/**
 * Protected {@code /itineraries} endpoints (TECHNICAL_DESIGN §C9; FR-050 – FR-067); used
 * through the authenticated client. Bodies are returned raw and parsed by the repository.
 */
public interface ItineraryApi {

    @POST("itineraries/generate")
    Call<ResponseBody> generate(@Body GenerateItineraryRequest request);

    @GET("itineraries")
    Call<ResponseBody> list(@Query("page") int page, @Query("page_size") int pageSize);

    @GET("itineraries/{id}")
    Call<ResponseBody> get(@Path("id") long id);

    @PATCH("itineraries/{id}")
    Call<ResponseBody> rename(@Path("id") long id, @Body TitleUpdateRequest request);

    /** The body is pre-serialised so that explicit {@code null} overrides are kept. */
    @PUT("itineraries/{id}/schedule")
    Call<ResponseBody> putSchedule(@Path("id") long id, @Body RequestBody request);

    @DELETE("itineraries/{id}")
    Call<ResponseBody> delete(@Path("id") long id);
}
