package com.keralaexplorer.app.data.auth;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Map;

/** Keystore AES-GCM token storage (DEVELOPMENT_PLAN Q-09; TECHNICAL_DESIGN §A4) on the device. */
@RunWith(AndroidJUnit4.class)
public class EncryptedTokenStoreInstrumentedTest {

    private static final String FILE = "token_store_test";
    private static final String ALIAS = "token_store_test_key";
    private static final StoredTokens TOKENS =
            new StoredTokens("access-plaintext-marker", "refresh-plaintext-marker");

    private Context context;
    private KeystoreTokenCipher cipher;

    @Before
    public void setUp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        cipher = new KeystoreTokenCipher(ALIAS);
        newStore().clear();
        cipher.deleteKey();
    }

    @After
    public void tearDown() {
        newStore().clear();
        cipher.deleteKey();
    }

    @Test
    public void savedTokens_surviveANewStoreInstance() {
        newStore().save(TOKENS);

        assertEquals(TOKENS, newStore().read());
    }

    @Test
    public void file_holdsOnlyCiphertext() {
        newStore().save(TOKENS);

        Map<String, ?> raw = preferences().getAll();
        assertFalse(raw.isEmpty());
        for (Object value : raw.values()) {
            String text = String.valueOf(value);
            assertFalse(text.contains("plaintext-marker"));
        }
    }

    @Test
    public void alteredCiphertext_clearsTheStore() {
        newStore().save(TOKENS);
        String stored = preferences().getString("access_token", null);
        char last = stored.charAt(stored.length() - 2);
        String altered = stored.substring(0, stored.length() - 2) + (last == 'A' ? 'B' : 'A')
                + stored.charAt(stored.length() - 1);
        preferences().edit().putString("access_token", altered).commit();

        assertNull(newStore().read());
        assertTrue(preferences().getAll().isEmpty());
    }

    @Test
    public void swappedSlots_areRejected() {
        newStore().save(TOKENS);
        SharedPreferences prefs = preferences();
        String access = prefs.getString("access_token", null);
        String refresh = prefs.getString("refresh_token", null);
        prefs.edit().putString("access_token", refresh).putString("refresh_token", access).commit();

        assertNull(newStore().read());
    }

    @Test
    public void lostKey_clearsTheStore() {
        newStore().save(TOKENS);
        cipher.deleteKey();

        assertNull(newStore().read());
        assertTrue(preferences().getAll().isEmpty());
    }

    @Test
    public void clear_removesTheSession() {
        EncryptedTokenStore store = newStore();
        store.save(TOKENS);
        store.clear();

        assertNull(store.read());
        assertNull(newStore().read());
    }

    private EncryptedTokenStore newStore() {
        return new EncryptedTokenStore(context, FILE, cipher);
    }

    private SharedPreferences preferences() {
        return context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }
}
