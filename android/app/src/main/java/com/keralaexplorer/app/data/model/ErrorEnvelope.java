package com.keralaexplorer.app.data.model;

import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

import java.util.List;

/** The API error envelope (TECHNICAL_DESIGN §C2.4). Unknown fields are ignored. */
public final class ErrorEnvelope {

    @SerializedName("error")
    @Nullable
    private Body error;

    @Nullable
    public Body getError() {
        return error;
    }

    /** {@code error} object. {@code message} is developer text and is never shown. */
    public static final class Body {

        @SerializedName("code")
        @Nullable
        private String code;

        @SerializedName("details")
        @Nullable
        private List<Detail> details;

        @SerializedName("request_id")
        @Nullable
        private String requestId;

        @Nullable
        public String getCode() {
            return code;
        }

        @Nullable
        public List<Detail> getDetails() {
            return details;
        }

        @Nullable
        public String getRequestId() {
            return requestId;
        }
    }

    /** One validation detail: {@code field} may be absent for model-level checks. */
    public static final class Detail {

        @SerializedName("field")
        @Nullable
        private String field;

        @SerializedName("code")
        @Nullable
        private String code;

        @Nullable
        public String getField() {
            return field;
        }

        @Nullable
        public String getCode() {
            return code;
        }
    }
}
