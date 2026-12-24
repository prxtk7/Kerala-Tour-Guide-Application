package com.keralaexplorer.app;

import android.content.Context;

import androidx.annotation.NonNull;
import androidx.annotation.VisibleForTesting;

import com.keralaexplorer.app.data.auth.EncryptedTokenStore;
import com.keralaexplorer.app.data.auth.KeystoreTokenCipher;
import com.keralaexplorer.app.data.auth.TokenStore;
import com.keralaexplorer.app.data.network.ApiClient;
import com.keralaexplorer.app.data.repository.AuthRepository;
import com.keralaexplorer.app.data.repository.CatalogueRepository;
import com.keralaexplorer.app.data.repository.ItineraryRepository;
import com.keralaexplorer.app.data.repository.PreferencesRepository;
import com.keralaexplorer.app.data.selection.SelectionStorage;
import com.keralaexplorer.app.data.selection.SelectionStore;
import com.keralaexplorer.app.data.selection.SessionScopedTokenStore;
import com.keralaexplorer.app.data.selection.SharedPreferencesSelectionStorage;

import okhttp3.OkHttpClient;
import retrofit2.Retrofit;

/** Process-wide dependencies, created once by {@link KeralaExplorerApp}. */
public final class AppContainer {

    /** Keystore alias of the token key (TECHNICAL_DESIGN §A4). */
    static final String TOKEN_KEY_ALIAS = "kerala_explorer_auth_tokens";

    private static volatile AppContainer instance;

    @NonNull
    private final TokenStore tokenStore;
    @NonNull
    private final AuthRepository authRepository;
    @NonNull
    private final CatalogueRepository catalogueRepository;
    @NonNull
    private final PreferencesRepository preferencesRepository;
    @NonNull
    private final ItineraryRepository itineraryRepository;
    @NonNull
    private final SelectionStore selectionStore;
    @NonNull
    private final OkHttpClient publicHttpClient;

    private AppContainer(@NonNull Context context) {
        this(new EncryptedTokenStore(context, EncryptedTokenStore.DEFAULT_FILE_NAME,
                        new KeystoreTokenCipher(TOKEN_KEY_ALIAS)),
                new SelectionStore(new SharedPreferencesSelectionStorage(context)),
                BuildConfig.API_BASE_URL, ApiClient.newClientBuilder().build());
    }

    /** Tests that do not use the selection: it is kept in memory only. */
    @VisibleForTesting
    public AppContainer(@NonNull TokenStore tokenStore, @NonNull String baseUrl,
                        @NonNull OkHttpClient baseClient) {
        this(tokenStore, new SelectionStore(new SelectionStorage.InMemory()), baseUrl, baseClient);
    }

    /**
     * @param tokenStore persistent token store; it is wrapped so that starting or ending a
     *                   session empties the selection (FR-040, shared devices)
     * @param baseClient OkHttp client with the app's timeouts; the auth, authenticated and
     *                   public clients are derived from it
     */
    @VisibleForTesting
    public AppContainer(@NonNull TokenStore tokenStore, @NonNull SelectionStore selectionStore,
                        @NonNull String baseUrl, @NonNull OkHttpClient baseClient) {
        this.tokenStore = new SessionScopedTokenStore(tokenStore, selectionStore);
        this.selectionStore = selectionStore;
        OkHttpClient authClient = ApiClient.authEndpointClient(baseClient);
        // One authenticated Retrofit instance: its TokenAuthenticator serialises refreshes for
        // every protected call (TECHNICAL_DESIGN §C2.2).
        Retrofit authenticated =
                ApiClient.createAuthenticated(baseUrl, authClient, this.tokenStore);
        authRepository = new AuthRepository(
                ApiClient.create(baseUrl, authClient), authenticated, this.tokenStore);
        preferencesRepository = new PreferencesRepository(authenticated, this.tokenStore);
        itineraryRepository = new ItineraryRepository(authenticated, this.tokenStore);
        // Catalogue endpoints are public (TECHNICAL_DESIGN §C7): no bearer token is sent.
        publicHttpClient = baseClient;
        catalogueRepository = new CatalogueRepository(ApiClient.create(baseUrl, baseClient));
    }

    static void init(@NonNull Context context) {
        if (instance == null) {
            synchronized (AppContainer.class) {
                if (instance == null) {
                    instance = new AppContainer(context.getApplicationContext());
                }
            }
        }
    }

    @NonNull
    public static AppContainer get() {
        AppContainer result = instance;
        if (result == null) {
            throw new IllegalStateException("AppContainer used before KeralaExplorerApp.onCreate");
        }
        return result;
    }

    @NonNull
    public TokenStore getTokenStore() {
        return tokenStore;
    }

    @NonNull
    public AuthRepository getAuthRepository() {
        return authRepository;
    }

    @NonNull
    public CatalogueRepository getCatalogueRepository() {
        return catalogueRepository;
    }

    @NonNull
    public PreferencesRepository getPreferencesRepository() {
        return preferencesRepository;
    }

    /** The signed-in user's itineraries (FR-050 – FR-067). */
    @NonNull
    public ItineraryRepository getItineraryRepository() {
        return itineraryRepository;
    }

    /** The trip selection held on the device (FR-040). */
    @NonNull
    public SelectionStore getSelectionStore() {
        return selectionStore;
    }

    /** Client without credentials, for public resources such as catalogue images. */
    @NonNull
    public OkHttpClient getPublicHttpClient() {
        return publicHttpClient;
    }

    /** Instrumented tests only: replaces the process-wide container. */
    @VisibleForTesting
    public static void replaceForTesting(@NonNull AppContainer container) {
        synchronized (AppContainer.class) {
            instance = container;
        }
    }
}
