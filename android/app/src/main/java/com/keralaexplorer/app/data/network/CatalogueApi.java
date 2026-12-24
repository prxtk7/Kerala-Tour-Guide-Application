package com.keralaexplorer.app.data.network;

import java.util.List;

import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.http.GET;
import retrofit2.http.Path;
import retrofit2.http.Query;

/**
 * Public catalogue endpoints (TECHNICAL_DESIGN §C6, §C7); no authentication. Bodies are returned
 * raw and parsed by the caller, so a malformed body is an unexpected response, not a network
 * failure.
 */
public interface CatalogueApi {

    @GET("districts")
    Call<ResponseBody> getDistricts();

    @GET("categories")
    Call<ResponseBody> getCategories();

    /** {@code null} or empty values are omitted from the query string. */
    @GET("destinations")
    Call<ResponseBody> getDestinations(@Query("q") String query,
                                       @Query("district") List<String> districts,
                                       @Query("category") List<String> categories,
                                       @Query("page") int page,
                                       @Query("page_size") int pageSize);

    /** All active destinations in one compact response (§C7.3); not paginated. */
    @GET("destinations/markers")
    Call<ResponseBody> getMarkers();

    @GET("destinations/{id}")
    Call<ResponseBody> getDestination(@Path("id") long id);
}
