package com.keralaexplorer.app.data.network;

import static org.junit.Assert.assertEquals;

import android.content.Context;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.keralaexplorer.app.data.auth.EncryptedTokenStore;
import com.keralaexplorer.app.data.auth.KeystoreTokenCipher;
import com.keralaexplorer.app.data.auth.StoredTokens;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BrokenBarrierException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import mockwebserver3.Dispatcher;
import mockwebserver3.MockResponse;
import mockwebserver3.MockWebServer;
import mockwebserver3.RecordedRequest;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.ResponseBody;
import retrofit2.Response;

/**
 * AC-005 (PRODUCT_REQUIREMENTS §7; DEVELOPMENT_PLAN Phase 3, M2 acceptance): five concurrent
 * requests made with an expired access token cause exactly one {@code POST /auth/refresh}
 * request, and all five original requests succeed. Uses the production client wiring
 * ({@link ApiClient#createAuthenticated}) and the Keystore-backed token store.
 */
@RunWith(AndroidJUnit4.class)
public class ConcurrentRefreshInstrumentedTest {

    private static final int CONCURRENT_REQUESTS = 5;
    private static final String TOKEN_FILE = "ac005_test_tokens";
    private static final String KEY_ALIAS = "ac005_test_token_key";

    private final AtomicInteger refreshRequests = new AtomicInteger();
    private final AtomicInteger expiredResponses = new AtomicInteger();
    private final AtomicInteger barrierTimeouts = new AtomicInteger();
    private final CyclicBarrier expiredTogether = new CyclicBarrier(CONCURRENT_REQUESTS);

    private MockWebServer server;
    private EncryptedTokenStore store;
    private KeystoreTokenCipher cipher;

    @Before
    public void setUp() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        cipher = new KeystoreTokenCipher(KEY_ALIAS);
        store = new EncryptedTokenStore(context, TOKEN_FILE, cipher);
        store.clear();
        store.save(new StoredTokens("expired-access", "refresh-1"));

        server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @Override
            public MockResponse dispatch(RecordedRequest request) throws InterruptedException {
                String path = request.getUrl().encodedPath();
                if (path.equals("/api/v1/auth/refresh")) {
                    refreshRequests.incrementAndGet();
                    boolean presentedCurrentToken = request.getBody() != null
                            && request.getBody().utf8().equals("{\"refresh_token\":\"refresh-1\"}");
                    if (!presentedCurrentToken) {
                        // A second refresh would present a rotated token: reuse → 401.
                        return json(401, "{\"error\":{\"code\":\"REFRESH_TOKEN_INVALID\","
                                + "\"message\":\"m\",\"details\":[],\"request_id\":\"r\"}}");
                    }
                    Thread.sleep(300); // keep the other requests waiting on the lock
                    return json(200, "{\"tokens\":{\"access_token\":\"fresh-access\","
                            + "\"token_type\":\"bearer\",\"expires_in\":1800,"
                            + "\"refresh_token\":\"refresh-2\",\"refresh_expires_in\":2592000}}");
                }
                if (path.equals("/api/v1/users/me")) {
                    String authorization = request.getHeaders().get("Authorization");
                    if ("Bearer fresh-access".equals(authorization)) {
                        return json(200, "{\"id\":17,\"email\":\"traveller@example.com\","
                                + "\"display_name\":\"Asha\",\"questionnaire_completed\":false,"
                                + "\"created_at\":\"2027-01-02T10:00:00Z\"}");
                    }
                    expiredResponses.incrementAndGet();
                    try {
                        // All five 401s are sent together, so all five reach the authenticator
                        // concurrently.
                        expiredTogether.await(10, TimeUnit.SECONDS);
                    } catch (BrokenBarrierException | TimeoutException e) {
                        barrierTimeouts.incrementAndGet();
                    }
                    return json(401, "{\"error\":{\"code\":\"TOKEN_EXPIRED\",\"message\":\"m\","
                            + "\"details\":[],\"request_id\":\"r\"}}");
                }
                return json(404, "{}");
            }
        });
        server.start(InetAddress.getLoopbackAddress(), 0);
    }

    @After
    public void tearDown() {
        server.close();
        store.clear();
        cipher.deleteKey();
    }

    @Test
    public void fiveConcurrentExpiredRequests_causeExactlyOneRefresh_andAllSucceed()
            throws Exception {
        String baseUrl = new HttpUrl.Builder()
                .scheme("http")
                .host("10.0.2.2")
                .port(server.getPort())
                .encodedPath("/api/v1/")
                .build()
                .toString();
        OkHttpClient authClient = ApiClient.authEndpointClient(ApiClient.newClientBuilder()
                .socketFactory(new LoopbackSocketFactory(server.getPort()))
                .build());
        UserApi api = ApiClient.createAuthenticated(baseUrl, authClient, store).create(UserApi.class);

        ExecutorService executor = Executors.newFixedThreadPool(CONCURRENT_REQUESTS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < CONCURRENT_REQUESTS; i++) {
            results.add(executor.submit(() -> {
                start.await();
                Response<ResponseBody> response = api.getCurrentUser().execute();
                if (response.body() != null) {
                    response.body().close();
                }
                return response.code();
            }));
        }
        start.countDown();
        for (Future<Integer> result : results) {
            assertEquals(Integer.valueOf(200), result.get(60, TimeUnit.SECONDS));
        }
        executor.shutdownNow();

        assertEquals("all five requests were sent with the expired token concurrently",
                0, barrierTimeouts.get());
        assertEquals(CONCURRENT_REQUESTS, expiredResponses.get());
        assertEquals("exactly one refresh request", 1, refreshRequests.get());
        assertEquals(new StoredTokens("fresh-access", "refresh-2"), store.read());
    }

    private static MockResponse json(int code, String body) {
        return new MockResponse.Builder()
                .code(code)
                .addHeader("Content-Type", "application/json")
                .body(body)
                .build();
    }
}
