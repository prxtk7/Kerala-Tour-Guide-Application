package com.keralaexplorer.app.data.auth;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;

import androidx.annotation.NonNull;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.KeyStoreException;
import java.security.UnrecoverableKeyException;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * AES-256-GCM with a non-exportable key generated in the Android Keystore (DEVELOPMENT_PLAN
 * Q-09). Keystore keys are not backed up or transferred, which is why the token file is excluded
 * from backup and device transfer (TECHNICAL_DESIGN §A4).
 */
public final class KeystoreTokenCipher implements TokenCipher {

    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String TRANSFORMATION = "AES/GCM/NoPadding";
    private static final int KEY_SIZE_BITS = 256;
    private static final int IV_LENGTH_BYTES = 12;
    private static final int TAG_LENGTH_BITS = 128;

    @NonNull
    private final String alias;

    public KeystoreTokenCipher(@NonNull String alias) {
        this.alias = alias;
    }

    @NonNull
    @Override
    public synchronized byte[] encrypt(@NonNull byte[] plaintext, @NonNull byte[] aad)
            throws GeneralSecurityException {
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        // The Keystore generates a random IV (randomized encryption is required by default).
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
        cipher.updateAAD(aad);
        byte[] ciphertext = cipher.doFinal(plaintext);
        byte[] iv = cipher.getIV();
        if (iv == null || iv.length != IV_LENGTH_BYTES) {
            throw new GeneralSecurityException("unexpected IV length");
        }
        return ByteBuffer.allocate(iv.length + ciphertext.length).put(iv).put(ciphertext).array();
    }

    @NonNull
    @Override
    public synchronized byte[] decrypt(@NonNull byte[] ivAndCiphertext, @NonNull byte[] aad)
            throws GeneralSecurityException {
        if (ivAndCiphertext.length <= IV_LENGTH_BYTES) {
            throw new GeneralSecurityException("ciphertext too short");
        }
        SecretKey key = getExistingKey();
        if (key == null) {
            // Never create a key to decrypt: data without its key is unreadable by definition.
            throw new UnrecoverableKeyException("token key is missing");
        }
        Cipher cipher = Cipher.getInstance(TRANSFORMATION);
        cipher.init(Cipher.DECRYPT_MODE, key,
                new GCMParameterSpec(TAG_LENGTH_BITS, ivAndCiphertext, 0, IV_LENGTH_BYTES));
        cipher.updateAAD(aad);
        return cipher.doFinal(ivAndCiphertext, IV_LENGTH_BYTES,
                ivAndCiphertext.length - IV_LENGTH_BYTES);
    }

    @Override
    public synchronized void deleteKey() {
        try {
            KeyStore keyStore = loadKeyStore();
            if (keyStore.containsAlias(alias)) {
                keyStore.deleteEntry(alias);
            }
        } catch (GeneralSecurityException | RuntimeException e) {
            // Nothing more can be done; a stale key without ciphertext is harmless.
        }
    }

    @NonNull
    private SecretKey getOrCreateKey() throws GeneralSecurityException {
        SecretKey existing = getExistingKey();
        if (existing != null) {
            return existing;
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        generator.init(new KeyGenParameterSpec.Builder(alias,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_SIZE_BITS)
                .build());
        return generator.generateKey();
    }

    private SecretKey getExistingKey() throws GeneralSecurityException {
        KeyStore keyStore = loadKeyStore();
        KeyStore.Entry entry = keyStore.getEntry(alias, null);
        if (entry == null) {
            return null;
        }
        if (!(entry instanceof KeyStore.SecretKeyEntry)) {
            throw new KeyStoreException("unexpected key entry type");
        }
        return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
    }

    @NonNull
    private static KeyStore loadKeyStore() throws GeneralSecurityException {
        KeyStore keyStore = KeyStore.getInstance(KEYSTORE);
        try {
            keyStore.load(null);
        } catch (IOException e) {
            throw new KeyStoreException("cannot load the Android Keystore", e);
        }
        return keyStore;
    }
}
