package com.keralaexplorer.app.data.network;

import com.keralaexplorer.app.data.model.PreferencesRequest;

import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.GET;
import retrofit2.http.PUT;

/** Protected {@code /users/*} endpoints (TECHNICAL_DESIGN §C5); used through the authenticated client. */
public interface UserApi {

    @GET("users/me")
    Call<ResponseBody> getCurrentUser();

    /** Travel preferences (§C5.5; FR-010, FR-011). */
    @GET("users/me/preferences")
    Call<ResponseBody> getPreferences();

    /** Full replacement of the travel preferences (§C5.6). */
    @PUT("users/me/preferences")
    Call<ResponseBody> putPreferences(@Body PreferencesRequest request);
}
