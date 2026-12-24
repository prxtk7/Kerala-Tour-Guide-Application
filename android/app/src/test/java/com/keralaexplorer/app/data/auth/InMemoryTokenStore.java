package com.keralaexplorer.app.data.auth;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/** JVM test double for {@link TokenStore}; the Keystore-backed store is tested on the emulator. */
public final class InMemoryTokenStore implements TokenStore {

    @Nullable
    private StoredTokens tokens;
    private int clearCount;

    public InMemoryTokenStore() {
    }

    public InMemoryTokenStore(@NonNull String accessToken, @NonNull String refreshToken) {
        tokens = new StoredTokens(accessToken, refreshToken);
    }

    @Nullable
    @Override
    public synchronized StoredTokens read() {
        return tokens;
    }

    @Override
    public synchronized void save(@NonNull StoredTokens tokens) {
        this.tokens = tokens;
    }

    @Override
    public synchronized void clear() {
        tokens = null;
        clearCount++;
    }

    public synchronized int getClearCount() {
        return clearCount;
    }
}
