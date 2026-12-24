package com.keralaexplorer.app.data.selection;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.keralaexplorer.app.data.auth.StoredTokens;
import com.keralaexplorer.app.data.auth.TokenStore;

/**
 * Keeps the trip selection (FR-040) to one session, so it never passes between people on a
 * shared device. Every token write goes through this store, so the session boundaries are seen in
 * one place:
 * <ul>
 *   <li>a session <em>starts</em> when tokens are saved while none are stored (login or
 *       registration; a token refresh replaces existing tokens and is not a new session);</li>
 *   <li>a session <em>ends</em> when the tokens are cleared (logout, or the server rejecting the
 *       refresh token).</li>
 * </ul>
 * Both empty the selection. A guest's selection therefore stays usable for the whole of guest
 * browsing and is dropped when someone signs in; a signed-in user's selection is dropped when the
 * session ends. A store that clears itself internally (undecryptable value) is covered by the next
 * sign-in, which then starts a new session.
 */
public final class SessionScopedTokenStore implements TokenStore {

    @NonNull
    private final TokenStore delegate;
    @NonNull
    private final SelectionStore selection;

    public SessionScopedTokenStore(@NonNull TokenStore delegate,
                                   @NonNull SelectionStore selection) {
        this.delegate = delegate;
        this.selection = selection;
    }

    @Nullable
    @Override
    public StoredTokens read() {
        return delegate.read();
    }

    @Override
    public synchronized void save(@NonNull StoredTokens tokens) {
        boolean newSession = delegate.read() == null;
        delegate.save(tokens);
        if (newSession) {
            selection.clear();
        }
    }

    @Override
    public synchronized void clear() {
        delegate.clear();
        selection.clear();
    }
}
