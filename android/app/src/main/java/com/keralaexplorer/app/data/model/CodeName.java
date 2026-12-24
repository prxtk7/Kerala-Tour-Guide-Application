package com.keralaexplorer.app.data.model;

import androidx.annotation.Nullable;

import com.google.gson.annotations.SerializedName;

/** A code with its display name: districts, categories (TECHNICAL_DESIGN §C6, §C7.1). */
public final class CodeName {

    @SerializedName("code")
    @Nullable
    private String code;

    @SerializedName("name")
    @Nullable
    private String name;

    public CodeName() {
    }

    public CodeName(@Nullable String code, @Nullable String name) {
        this.code = code;
        this.name = name;
    }

    @Nullable
    public String getCode() {
        return code;
    }

    @Nullable
    public String getName() {
        return name;
    }

    public boolean isComplete() {
        return code != null && !code.isEmpty() && name != null && !name.isEmpty();
    }
}
