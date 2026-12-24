package com.keralaexplorer.app.ui.catalogue;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.IOException;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Loads the single detail image (FR-023) with the app's OkHttp client, downsampled to the view
 * width. Images come only from application-controlled storage ({@code image.url}, §C7.4).
 * A failed or oversized image is simply not shown.
 */
final class RemoteImage {

    /** Larger images are not decoded. */
    private static final long MAX_BYTES = 8L * 1024 * 1024;

    interface Listener {
        void onLoaded(@NonNull Bitmap bitmap);

        void onFailed();
    }

    private RemoteImage() {
    }

    /** Returns the call so the caller can cancel it. Listener runs on the view's thread. */
    @Nullable
    static Call load(@NonNull OkHttpClient client, @NonNull String url,
                     @NonNull ImageView target, int targetWidthPx, @NonNull Listener listener) {
        if (!DestinationFacts.isWebLink(url)) {
            listener.onFailed();
            return null;
        }
        Request request;
        try {
            request = new Request.Builder().url(url).get().build();
        } catch (IllegalArgumentException e) {
            listener.onFailed();
            return null;
        }
        Call call = client.newCall(request);
        call.enqueue(new Callback() {
            @Override
            public void onFailure(@NonNull Call call, @NonNull IOException e) {
                if (!call.isCanceled()) {
                    target.post(listener::onFailed);
                }
            }

            @Override
            public void onResponse(@NonNull Call call, @NonNull Response response) {
                Bitmap bitmap = null;
                try (ResponseBody body = response.body()) {
                    if (response.isSuccessful() && body.contentLength() <= MAX_BYTES) {
                        byte[] bytes = body.bytes();
                        if (bytes.length <= MAX_BYTES) {
                            bitmap = decode(bytes, targetWidthPx);
                        }
                    }
                } catch (IOException | RuntimeException e) {
                    bitmap = null;
                }
                if (call.isCanceled()) {
                    return;
                }
                Bitmap result = bitmap;
                target.post(() -> {
                    if (result != null) {
                        listener.onLoaded(result);
                    } else {
                        listener.onFailed();
                    }
                });
            }
        });
        return call;
    }

    @Nullable
    private static Bitmap decode(@NonNull byte[] bytes, int targetWidthPx) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        int sample = 1;
        while (targetWidthPx > 0 && bounds.outWidth / (sample * 2) >= targetWidthPx) {
            sample *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sample;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }
}
