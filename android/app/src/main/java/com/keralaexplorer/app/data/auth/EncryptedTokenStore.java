package com.keralaexplorer.app.data.auth;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

/**
 * {@link TokenStore} backed by a private {@link SharedPreferences} file holding tokens encrypted
 * with a {@link TokenCipher} (DEVELOPMENT_PLAN Q-09; Jetpack Security is not used, VF-24).
 *
 * <p>The file is excluded from cloud backup and device-to-device transfer by
 * {@code res/xml/data_extraction_rules.xml} and {@code res/xml/backup_rules.xml}
 * (TECHNICAL_DESIGN §A4). Decrypted tokens are cached in memory, so the Keystore is used only
 * when tokens change or the process starts. Any decryption failure clears the store.
 */
public final class EncryptedTokenStore implements TokenStore {

    /** Production file name; must match the backup and data extraction rules. */
    public static final String DEFAULT_FILE_NAME = "auth_tokens";

    private static final String KEY_FORMAT = "format";
    private static final String KEY_ACCESS = "access_token";
    private static final String KEY_REFRESH = "refresh_token";
    private static final int FORMAT_VERSION = 1;

    @NonNull
    private final SharedPreferences preferences;
    @NonNull
    private final TokenCipher cipher;

    @Nullable
    private StoredTokens cached;
    private boolean loaded;

    public EncryptedTokenStore(@NonNull Context context, @NonNull String fileName,
                               @NonNull TokenCipher cipher) {
        this.preferences = context.getApplicationContext()
                .getSharedPreferences(fileName, Context.MODE_PRIVATE);
        this.cipher = cipher;
    }

    @Nullable
    @Override
    public synchronized StoredTokens read() {
        if (!loaded) {
            cached = load();
            loaded = true;
        }
        return cached;
    }

    @Override
    public synchronized void save(@NonNull StoredTokens tokens) {
        // The in-memory copy is authoritative for this process even if persisting fails, so a
        // refresh that already rotated the token on the server is never lost mid-session.
        cached = tokens;
        loaded = true;
        try {
            String access = encode(KEY_ACCESS, tokens.getAccessToken());
            String refresh = encode(KEY_REFRESH, tokens.getRefreshToken());
            preferences.edit()
                    .putInt(KEY_FORMAT, FORMAT_VERSION)
                    .putString(KEY_ACCESS, access)
                    .putString(KEY_REFRESH, refresh)
                    .commit();
        } catch (GeneralSecurityException | RuntimeException e) {
            // Do not keep an older encrypted session on disk that no longer matches memory.
            preferences.edit().clear().commit();
        }
    }

    @Override
    public synchronized void clear() {
        cached = null;
        loaded = true;
        preferences.edit().clear().commit();
    }

    @Nullable
    private StoredTokens load() {
        String access = preferences.getString(KEY_ACCESS, null);
        String refresh = preferences.getString(KEY_REFRESH, null);
        if (access == null && refresh == null) {
            return null;
        }
        try {
            if (access == null || refresh == null
                    || preferences.getInt(KEY_FORMAT, 0) != FORMAT_VERSION) {
                throw new GeneralSecurityException("incomplete or unknown token record");
            }
            return new StoredTokens(decode(KEY_ACCESS, access), decode(KEY_REFRESH, refresh));
        } catch (GeneralSecurityException | RuntimeException e) {
            // Unreadable (altered data, lost or invalidated key): no session, log in again.
            preferences.edit().clear().commit();
            cipher.deleteKey();
            return null;
        }
    }

    @NonNull
    private String encode(@NonNull String slot, @NonNull String value)
            throws GeneralSecurityException {
        byte[] blob = cipher.encrypt(value.getBytes(StandardCharsets.UTF_8), aad(slot));
        return Base64.encodeToString(blob, Base64.NO_WRAP);
    }

    @NonNull
    private String decode(@NonNull String slot, @NonNull String encoded)
            throws GeneralSecurityException {
        byte[] blob;
        try {
            blob = Base64.decode(encoded, Base64.NO_WRAP);
        } catch (IllegalArgumentException e) {
            throw new GeneralSecurityException("token record is not Base64", e);
        }
        return new String(cipher.decrypt(blob, aad(slot)), StandardCharsets.UTF_8);
    }

    @NonNull
    private static byte[] aad(@NonNull String slot) {
        return ("kerala-explorer/" + slot + "/v" + FORMAT_VERSION).getBytes(StandardCharsets.UTF_8);
    }
}
