package com.keralaexplorer.app.data.auth;

import androidx.annotation.NonNull;

import java.security.GeneralSecurityException;

/** Authenticated encryption of token values; {@code aad} binds a value to its storage slot. */
public interface TokenCipher {

    /** Returns the IV followed by the ciphertext and tag. */
    @NonNull
    byte[] encrypt(@NonNull byte[] plaintext, @NonNull byte[] aad) throws GeneralSecurityException;

    /** Reverses {@link #encrypt}; throws if the key is missing or the data was altered. */
    @NonNull
    byte[] decrypt(@NonNull byte[] ivAndCiphertext, @NonNull byte[] aad)
            throws GeneralSecurityException;

    /** Deletes the key, so any remaining ciphertext becomes unreadable. */
    void deleteKey();
}
