package com.keralaexplorer.app.data.network;

import com.keralaexplorer.app.data.model.LoginRequest;
import com.keralaexplorer.app.data.model.RefreshTokenRequest;
import com.keralaexplorer.app.data.model.RegisterRequest;

import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.http.Body;
import retrofit2.http.POST;

/**
 * {@code /auth/*} (TECHNICAL_DESIGN §C4). Used only through a client without the bearer
 * interceptor or the authenticator. Bodies are returned raw and parsed by the caller, so a
 * malformed body is reported as an unexpected response rather than a network failure.
 */
public interface AuthApi {

    @POST("auth/register")
    Call<ResponseBody> register(@Body RegisterRequest request);

    @POST("auth/login")
    Call<ResponseBody> login(@Body LoginRequest request);

    @POST("auth/refresh")
    Call<ResponseBody> refresh(@Body RefreshTokenRequest request);

    @POST("auth/logout")
    Call<ResponseBody> logout(@Body RefreshTokenRequest request);
}
