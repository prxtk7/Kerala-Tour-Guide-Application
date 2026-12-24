package com.keralaexplorer.app.data.auth;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * Holds the session tokens (TECHNICAL_DESIGN §A4, DEVELOPMENT_PLAN Q-09). Implementations are
 * thread-safe: the authenticator reads and writes from OkHttp threads.
 */
public interface TokenStore {

    /**
     * Returns the stored tokens, or {@code null} when there is no session. A stored value that
     * cannot be decrypted is treated as no session: the store clears itself, so the user must
     * log in again.
     */
    @Nullable
    StoredTokens read();

    /** Replaces the stored tokens. */
    void save(@NonNull StoredTokens tokens);

    /** Removes the stored tokens. */
    void clear();
}
