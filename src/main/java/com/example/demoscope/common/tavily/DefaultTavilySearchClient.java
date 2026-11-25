package com.example.demoscope.common.tavily;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

public class DefaultTavilySearchClient implements TavilySearchClient {

    private final String apiKey;
    private final Duration timeout;
    private final URI searchUri;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public DefaultTavilySearchClient(
            String apiKey,
            String baseUrl,
            Duration timeout) {
        this.apiKey = apiKey;
        this.timeout = requirePositiveTimeout(timeout);
        this.searchUri = searchUri(baseUrl);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(timeout)
                .build();
        this.objectMapper = new ObjectMapper();
    }

    @Override
    public TavilySearchResponse search(TavilySearchRequest request) {
        com.example.demoscope.common.llm.QuestionReviewBudgetContext.check();
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("Tavily API key is not configured");
        }
        if (!apiKey.codePoints().allMatch(codePoint -> codePoint >= 0x21 && codePoint <= 0x7E)) {
            throw new IllegalStateException("Tavily API key is invalid");
        }
        Objects.requireNonNull(request, "request");

        HttpRequest httpRequest = HttpRequest.newBuilder()
                .uri(searchUri)
                .timeout(com.example.demoscope.common.llm.QuestionReviewBudgetContext.timeout(timeout))
                .header("Authorization", "Bearer " + apiKey)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody(request), StandardCharsets.UTF_8))
                .build();

        HttpResponse<String> response;
        try {
            response = httpClient.send(
                    httpRequest,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        }
        catch (HttpTimeoutException exception) {
            throw new TavilySearchException(
                    "Tavily search request timed out",
                    null,
                    null,
                    exception);
        }
        catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new TavilySearchException(
                    "Tavily search request was interrupted",
                    null,
                    null,
                    exception);
        }
        catch (IOException exception) {
            throw new TavilySearchException(
                    "Tavily search request failed",
                    null,
                    null,
                    exception);
        }

        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            throw new TavilySearchException(
                    "Tavily search request failed: HTTP " + response.statusCode(),
                    response.statusCode(),
                    response.body());
        }
        return parseResponse(response.statusCode(), response.body());
    }

    private String requestBody(TavilySearchRequest request) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("query", request.query());
        ArrayNode domains = body.putArray("include_domains");
        request.includeDomains().forEach(domains::add);
        body.put("max_results", request.maxResults());
        return body.toString();
    }

    private TavilySearchResponse parseResponse(int statusCode, String rawResponseJson) {
        JsonNode root;
        try {
            root = objectMapper.readTree(rawResponseJson);
        }
        catch (JsonProcessingException exception) {
            throw new TavilySearchException(
                    "Tavily search response was not valid JSON",
                    statusCode,
                    rawResponseJson,
                    exception);
        }
        JsonNode resultNodes = root == null ? null : root.get("results");
        if (resultNodes == null || !resultNodes.isArray()) {
            throw new TavilySearchException(
                    "Tavily search response did not contain a results array",
                    statusCode,
                    rawResponseJson);
        }

        List<TavilySearchResult> results = new ArrayList<>(resultNodes.size());
        try {
            for (JsonNode resultNode : resultNodes) {
                results.add(new TavilySearchResult(
                        textValue(resultNode, "title"),
                        textValue(resultNode, "url"),
                        textValue(resultNode, "content"),
                        scoreValue(resultNode)));
            }
        }
        catch (IllegalArgumentException exception) {
            throw new TavilySearchException(
                    "Tavily search response contained an invalid result",
                    statusCode,
                    rawResponseJson,
                    exception);
        }
        return new TavilySearchResponse(results, rawResponseJson);
    }

    private String textValue(JsonNode node, String fieldName) {
        JsonNode value = node.get(fieldName);
        return value != null && value.isTextual() ? value.textValue() : null;
    }

    private double scoreValue(JsonNode node) {
        JsonNode score = node.get("score");
        return score != null && score.isNumber() ? score.doubleValue() : Double.NaN;
    }

    private static Duration requirePositiveTimeout(Duration timeout) {
        Objects.requireNonNull(timeout, "timeout");
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout must be positive");
        }
        return timeout;
    }

    private static URI searchUri(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("baseUrl must not be blank");
        }

        URI baseUri;
        try {
            baseUri = URI.create(baseUrl.trim());
        }
        catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("baseUrl must be a valid URI", exception);
        }
        if (!baseUri.isAbsolute() || baseUri.getHost() == null || baseUri.getHost().isBlank()) {
            throw new IllegalArgumentException("baseUrl must be an absolute URI with a host");
        }
        if (baseUri.getUserInfo() != null
                || baseUri.getQuery() != null
                || baseUri.getFragment() != null) {
            throw new IllegalArgumentException("baseUrl must not contain user info, query, or fragment");
        }
        String path = baseUri.getRawPath();
        if (path != null && !path.isEmpty() && !"/".equals(path)) {
            throw new IllegalArgumentException("baseUrl path must be empty or /");
        }

        String scheme = baseUri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme)
                && !("http".equals(scheme) && isAllowedLoopbackHost(baseUri.getHost()))) {
            throw new IllegalArgumentException(
                    "baseUrl must use HTTPS, except HTTP is allowed for loopback hosts");
        }
        return baseUri.resolve("/search");
    }

    private static boolean isAllowedLoopbackHost(String host) {
        String normalized = host.toLowerCase(Locale.ROOT);
        if (normalized.startsWith("[") && normalized.endsWith("]")) {
            normalized = normalized.substring(1, normalized.length() - 1);
        }
        return "127.0.0.1".equals(normalized)
                || "localhost".equals(normalized)
                || "::1".equals(normalized);
    }
}
