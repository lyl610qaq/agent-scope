package com.example.demoscope.common.tavily;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

class DefaultTavilySearchClientTest {

    private static final String API_KEY = "secret-tavily-key";
    private static final String SECRET_SENTINEL = "SECRET-SENTINEL-DO-NOT-LEAK";
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void requestTrimsValuesCopiesDomainsAndValidatesLimits() {
        List<String> domains = new ArrayList<>(List.of(" docs.spring.io ", "stackoverflow.com"));

        TavilySearchRequest request = new TavilySearchRequest(
                "  Spring WebSocket heartbeat  ",
                domains,
                10);
        domains.clear();

        assertEquals("Spring WebSocket heartbeat", request.query());
        assertEquals(List.of("docs.spring.io", "stackoverflow.com"), request.includeDomains());
        assertThrows(UnsupportedOperationException.class, () -> request.includeDomains().add("example.com"));
        assertThrows(
                IllegalArgumentException.class,
                () -> new TavilySearchRequest(" ", List.of("docs.spring.io"), 1));
        assertThrows(
                IllegalArgumentException.class,
                () -> new TavilySearchRequest("query", List.of(" "), 1));
        assertThrows(
                IllegalArgumentException.class,
                () -> new TavilySearchRequest("query", List.of("docs.spring.io"), 0));
        assertThrows(
                IllegalArgumentException.class,
                () -> new TavilySearchRequest("query", List.of("docs.spring.io"), 21));
    }

    @Test
    void requestAllowsAtMostThreeHundredIncludedDomains() {
        List<String> maximumDomains = Collections.nCopies(300, "docs.example.com");

        TavilySearchRequest request = new TavilySearchRequest("query", maximumDomains, 1);

        assertEquals(300, request.includeDomains().size());
        assertThrows(
                IllegalArgumentException.class,
                () -> new TavilySearchRequest(
                        "query",
                        Collections.nCopies(301, "docs.example.com"),
                        1));
    }

    @Test
    void baseUrlRequiresSafeAbsoluteRootUri() {
        assertDoesNotThrow(() -> new DefaultTavilySearchClient(
                API_KEY,
                "https://enterprise-tavily-proxy.example.com/",
                Duration.ofSeconds(1)));
        assertDoesNotThrow(() -> new DefaultTavilySearchClient(
                API_KEY,
                "http://localhost:8080/",
                Duration.ofSeconds(1)));
        assertDoesNotThrow(() -> new DefaultTavilySearchClient(
                API_KEY,
                "http://[::1]:8080/",
                Duration.ofSeconds(1)));

        assertThrows(
                IllegalArgumentException.class,
                () -> new DefaultTavilySearchClient(
                        API_KEY,
                        "http://example.com",
                        Duration.ofSeconds(1)));
        assertThrows(
                IllegalArgumentException.class,
                () -> new DefaultTavilySearchClient(
                        API_KEY,
                        "https://proxy.example.com/v1",
                        Duration.ofSeconds(1)));
        assertThrows(
                IllegalArgumentException.class,
                () -> new DefaultTavilySearchClient(
                        API_KEY,
                        "https://proxy.example.com?tenant=one",
                        Duration.ofSeconds(1)));
        assertThrows(
                IllegalArgumentException.class,
                () -> new DefaultTavilySearchClient(
                        API_KEY,
                        "https://proxy.example.com#search",
                        Duration.ofSeconds(1)));
        assertThrows(
                IllegalArgumentException.class,
                () -> new DefaultTavilySearchClient(
                        API_KEY,
                        "https://user:password@proxy.example.com",
                        Duration.ofSeconds(1)));
        assertThrows(
                IllegalArgumentException.class,
                () -> new DefaultTavilySearchClient(
                        API_KEY,
                        "/relative",
                        Duration.ofSeconds(1)));
    }

    @Test
    void resultAndResponseValidateAndDefensivelyCopyValues() {
        TavilySearchResult result = new TavilySearchResult(
                "  Spring Framework Reference  ",
                "  https://docs.spring.io/spring-framework/reference/web/websocket.html  ",
                "  WebSocket API reference.  ",
                0.95);
        List<TavilySearchResult> mutableResults = new ArrayList<>(List.of(result));

        TavilySearchResponse response = new TavilySearchResponse(mutableResults);
        mutableResults.clear();

        assertEquals("Spring Framework Reference", result.title());
        assertEquals(
                "https://docs.spring.io/spring-framework/reference/web/websocket.html",
                result.url());
        assertEquals("WebSocket API reference.", result.content());
        assertEquals(List.of(result), response.results());
        assertThrows(UnsupportedOperationException.class, () -> response.results().clear());
        assertThrows(
                IllegalArgumentException.class,
                () -> new TavilySearchResult(" ", "https://example.com", "content", 0.5));
        assertThrows(
                IllegalArgumentException.class,
                () -> new TavilySearchResult("title", " ", "content", 0.5));
        assertThrows(
                IllegalArgumentException.class,
                () -> new TavilySearchResult("title", "https://example.com", " ", 0.5));
        assertThrows(
                IllegalArgumentException.class,
                () -> new TavilySearchResult("title", "https://example.com", "content", Double.NaN));
        assertThrows(
                IllegalArgumentException.class,
                () -> new TavilySearchResult(
                        "title",
                        "https://example.com",
                        "content",
                        Double.POSITIVE_INFINITY));
    }

    @Test
    void sendsOnlyExpectedSearchFieldsAndMapsResponseWhilePreservingRawBody() throws Exception {
        AtomicReference<String> method = new AtomicReference<>();
        AtomicReference<String> path = new AtomicReference<>();
        AtomicReference<String> authorization = new AtomicReference<>();
        AtomicReference<String> contentType = new AtomicReference<>();
        AtomicReference<String> requestBody = new AtomicReference<>();
        String rawResponse = """
                  {
                    "query": "Spring WebSocket heartbeat",
                    "unknown_top_level": "ignored",
                    "results": [
                      {
                        "title": "Spring WebSocket",
                        "url": "https://docs.spring.io/spring-framework/reference/web/websocket.html",
                        "content": "Official reference",
                        "score": 0.97,
                        "unknown_result_field": true
                      }
                    ]
                  }
                """;
        startServer(exchange -> {
            method.set(exchange.getRequestMethod());
            path.set(exchange.getRequestURI().getPath());
            authorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            contentType.set(exchange.getRequestHeaders().getFirst("Content-Type"));
            requestBody.set(readBody(exchange));
            respond(exchange, 200, rawResponse);
        });
        DefaultTavilySearchClient client = new DefaultTavilySearchClient(
                API_KEY,
                baseUrl() + "/",
                Duration.ofSeconds(2));

        TavilySearchResponse response = client.search(new TavilySearchRequest(
                " Spring WebSocket heartbeat ",
                List.of(" docs.spring.io ", " stackoverflow.com "),
                5));

        assertEquals("POST", method.get());
        assertEquals("/search", path.get());
        assertEquals("Bearer " + API_KEY, authorization.get());
        assertEquals("application/json", contentType.get());
        JsonNode sentJson = OBJECT_MAPPER.readTree(requestBody.get());
        assertEquals(3, sentJson.size());
        assertEquals("Spring WebSocket heartbeat", sentJson.path("query").asText());
        assertEquals(
                List.of("docs.spring.io", "stackoverflow.com"),
                OBJECT_MAPPER.convertValue(sentJson.path("include_domains"), List.class));
        assertEquals(5, sentJson.path("max_results").asInt());
        assertFalse(requestBody.get().contains(API_KEY));

        assertEquals(rawResponse, response.rawResponseJson());
        assertEquals(1, response.results().size());
        TavilySearchResult result = response.results().get(0);
        assertEquals("Spring WebSocket", result.title());
        assertEquals(
                "https://docs.spring.io/spring-framework/reference/web/websocket.html",
                result.url());
        assertEquals("Official reference", result.content());
        assertEquals(0.97, result.score());
    }

    @Test
    void blankApiKeyFailsBeforeSendingRequest() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        startServer(exchange -> {
            requests.incrementAndGet();
            respond(exchange, 200, "{\"results\":[]}");
        });
        TavilySearchClient client = new DefaultTavilySearchClient(
                " \t ",
                baseUrl(),
                Duration.ofSeconds(1));

        IllegalStateException error = assertThrows(
                IllegalStateException.class,
                () -> client.search(validRequest()));

        assertEquals("Tavily API key is not configured", error.getMessage());
        assertEquals(0, requests.get());
    }

    @ParameterizedTest
    @MethodSource("invalidApiKeys")
    void invalidApiKeyFailsBeforeRequestWithoutLeakingSecret(String invalidApiKey)
            throws Exception {
        AtomicInteger requests = new AtomicInteger();
        startServer(exchange -> {
            requests.incrementAndGet();
            respond(exchange, 200, "{\"results\":[]}");
        });
        TavilySearchClient client = new DefaultTavilySearchClient(
                invalidApiKey,
                baseUrl(),
                Duration.ofSeconds(1));

        IllegalStateException error = assertThrows(
                IllegalStateException.class,
                () -> client.search(validRequest()));

        assertEquals("Tavily API key is invalid", error.getMessage());
        assertFalse(error.getMessage().contains(SECRET_SENTINEL));
        assertFalse(error.toString().contains(SECRET_SENTINEL));
        assertFalse(allMessages(error).contains(SECRET_SENTINEL));
        assertNull(error.getCause());
        assertEquals(0, requests.get());
    }

    @Test
    void nonSuccessfulResponsesIncludeStatusWithoutLeakingApiKey() throws Exception {
        String rawResponse = "{\"error\":\"remote failure\"}";
        startServer(exchange -> respond(exchange, 500, rawResponse));
        DefaultTavilySearchClient client = client(Duration.ofSeconds(1));

        TavilySearchException error = assertThrows(
                TavilySearchException.class,
                () -> client.search(validRequest()));

        assertEquals(Integer.valueOf(500), error.statusCode());
        assertEquals(rawResponse, error.rawResponseJson());
        assertTrue(error.getMessage().contains("500"));
        assertFalse(error.getMessage().contains(rawResponse));
        assertFalse(error.toString().contains(rawResponse));
        assertFalse(allMessages(error).contains(API_KEY));
    }

    @Test
    void clientErrorsAlsoIncludeStatus() throws Exception {
        String rawResponse = "{\"error\":\"invalid request\"}";
        startServer(exchange -> respond(exchange, 400, rawResponse));
        DefaultTavilySearchClient client = client(Duration.ofSeconds(1));

        TavilySearchException error = assertThrows(
                TavilySearchException.class,
                () -> client.search(validRequest()));

        assertEquals(Integer.valueOf(400), error.statusCode());
        assertEquals(rawResponse, error.rawResponseJson());
        assertTrue(error.getMessage().contains("400"));
        assertFalse(error.getMessage().contains(rawResponse));
        assertFalse(allMessages(error).contains(API_KEY));
    }

    @Test
    void invalidJsonHasClearErrorWithoutLeakingApiKey() throws Exception {
        String rawResponse = "{not-json";
        startServer(exchange -> respond(exchange, 200, rawResponse));
        DefaultTavilySearchClient client = client(Duration.ofSeconds(1));

        TavilySearchException error = assertThrows(
                TavilySearchException.class,
                () -> client.search(validRequest()));

        assertEquals(Integer.valueOf(200), error.statusCode());
        assertEquals(rawResponse, error.rawResponseJson());
        assertTrue(error.getMessage().contains("valid JSON"));
        assertInstanceOf(JsonProcessingException.class, error.getCause());
        assertFalse(error.getMessage().contains(rawResponse));
        assertFalse(error.toString().contains(rawResponse));
        assertFalse(allMessages(error).contains(API_KEY));
    }

    @Test
    void missingResultsHasStructuredResponseDetailsAndClearMessage() throws Exception {
        String rawResponse = "{\"query\":\"Spring WebSocket\"}";
        startServer(exchange -> respond(exchange, 200, rawResponse));
        DefaultTavilySearchClient client = client(Duration.ofSeconds(1));

        TavilySearchException error = assertThrows(
                TavilySearchException.class,
                () -> client.search(validRequest()));

        assertEquals(Integer.valueOf(200), error.statusCode());
        assertEquals(rawResponse, error.rawResponseJson());
        assertTrue(error.getMessage().contains("results"));
        assertEquals(null, error.getCause());
        assertFalse(error.getMessage().contains(rawResponse));
        assertFalse(error.toString().contains(rawResponse));
    }

    @Test
    void invalidResultPreservesValidationCauseAndRawResponse() throws Exception {
        String rawResponse = """
                {"results":[{"url":"https://example.com","content":"content","score":0.5}]}
                """;
        startServer(exchange -> respond(exchange, 200, rawResponse));
        DefaultTavilySearchClient client = client(Duration.ofSeconds(1));

        TavilySearchException error = assertThrows(
                TavilySearchException.class,
                () -> client.search(validRequest()));

        assertEquals(Integer.valueOf(200), error.statusCode());
        assertEquals(rawResponse, error.rawResponseJson());
        assertTrue(error.getMessage().contains("invalid result"));
        assertInstanceOf(IllegalArgumentException.class, error.getCause());
        assertFalse(error.getMessage().contains(rawResponse));
        assertFalse(error.toString().contains(rawResponse));
    }

    @Test
    void requestTimeoutHasClearErrorWithoutLeakingApiKey() throws Exception {
        startServer(exchange -> {
            try {
                Thread.sleep(500);
                respond(exchange, 200, "{\"results\":[]}");
            }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            catch (IOException ignored) {
                // The client is expected to close the exchange after timing out.
            }
        });
        DefaultTavilySearchClient client = client(Duration.ofMillis(50));

        TavilySearchException error = assertThrows(
                TavilySearchException.class,
                () -> client.search(validRequest()));

        assertEquals(null, error.statusCode());
        assertEquals(null, error.rawResponseJson());
        assertTrue(error.getMessage().contains("timed out"));
        assertInstanceOf(HttpTimeoutException.class, error.getCause());
        assertFalse(allMessages(error).contains(API_KEY));
    }

    @Test
    void interruptedRequestRestoresInterruptFlagWithoutLeakingApiKey() throws Exception {
        startServer(exchange -> respond(exchange, 200, "{\"results\":[]}"));
        DefaultTavilySearchClient client = client(Duration.ofSeconds(2));
        AtomicReference<Throwable> thrown = new AtomicReference<>();
        AtomicBoolean interruptFlag = new AtomicBoolean();
        Thread thread = new Thread(() -> {
            try {
                Thread.currentThread().interrupt();
                client.search(validRequest());
            }
            catch (Throwable error) {
                thrown.set(error);
                interruptFlag.set(Thread.currentThread().isInterrupted());
            }
            finally {
                Thread.interrupted();
            }
        });

        try {
            thread.start();
            thread.join(2_000);

            assertFalse(thread.isAlive());
            TavilySearchException error = assertInstanceOf(TavilySearchException.class, thrown.get());
            assertEquals(null, error.statusCode());
            assertEquals(null, error.rawResponseJson());
            assertTrue(error.getMessage().contains("interrupted"));
            assertTrue(interruptFlag.get());
            assertFalse(allMessages(error).contains(API_KEY));
        }
        finally {
            if (thread.isAlive()) {
                thread.interrupt();
                thread.join(2_000);
            }
        }
    }

    private DefaultTavilySearchClient client(Duration timeout) {
        return new DefaultTavilySearchClient(API_KEY, baseUrl(), timeout);
    }

    private TavilySearchRequest validRequest() {
        return new TavilySearchRequest("Spring WebSocket", List.of("docs.spring.io"), 5);
    }

    private static Stream<String> invalidApiKeys() {
        return Stream.of(
                SECRET_SENTINEL + "\rInjected-Header",
                SECRET_SENTINEL + "\nInjected-Header",
                SECRET_SENTINEL + "\u0001control",
                SECRET_SENTINEL + " internal-space",
                SECRET_SENTINEL + "密钥");
    }

    private void startServer(HttpHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/search", handler);
        server.start();
    }

    private String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    private String readBody(HttpExchange exchange) throws IOException {
        return new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
    }

    private void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private String allMessages(Throwable error) {
        StringBuilder messages = new StringBuilder();
        Throwable current = error;
        while (current != null) {
            messages.append(current.getMessage()).append('\n');
            current = current.getCause();
        }
        return messages.toString();
    }
}
