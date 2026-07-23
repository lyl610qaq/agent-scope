package com.example.demoscope.biz.evidence;

import com.example.demoscope.common.tavily.TavilySearchClient;
import com.example.demoscope.common.tavily.TavilySearchException;
import com.example.demoscope.common.tavily.TavilySearchRequest;
import com.example.demoscope.common.tavily.TavilySearchResponse;
import com.example.demoscope.common.tavily.TavilySearchResult;
import com.example.demoscope.common.tool.FunctionTool;
import com.example.demoscope.common.tool.FunctionToolDefinition;
import com.example.demoscope.common.tool.SensitiveJsonSanitizer;
import com.example.demoscope.common.tool.ToolCallArguments;
import com.example.demoscope.common.tool.ToolCallContext;
import com.example.demoscope.common.tool.ToolCallResult;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

public class ComponentEvidenceTool implements FunctionTool {

    private static final String TOOL_NAME = "search_component_evidence";
    private static final String OFFICIAL_DOC = "OFFICIAL_DOC";
    private static final String STACK_OVERFLOW = "STACK_OVERFLOW";
    private static final FunctionToolDefinition DEFINITION = new FunctionToolDefinition(
            TOOL_NAME,
            "Search official component documentation and Stack Overflow evidence before "
                    + "answering backend technical questions.",
            Map.of(
                    "type", "object",
                    "properties", Map.of(
                            "question", Map.of("type", "string"),
                            "componentHint", Map.of("type", "string"),
                            "keywords", Map.of(
                                    "type", "array",
                                    "items", Map.of("type", "string")),
                            "maxResults", Map.of(
                                    "type", "integer",
                                    "minimum", 1,
                                    "maximum", 10)),
                    "required", List.of("question")));
    private static final Comparator<QualifiedEvidence> SCORE_ORDER =
            Comparator.comparingDouble(QualifiedEvidence::score).reversed();

    private final ComponentKnowledgeConfigRepository repository;
    private final TavilySearchClient tavily;
    private final EvidenceSearchRecorder recorder;
    private final ObjectMapper objectMapper;
    private final SensitiveJsonSanitizer sanitizer;
    private final int defaultMaxResults;

    public ComponentEvidenceTool(
            ComponentKnowledgeConfigRepository repository,
            TavilySearchClient tavily,
            EvidenceSearchRecorder recorder,
            ObjectMapper objectMapper,
            int defaultMaxResults) {
        this.repository = Objects.requireNonNull(repository, "repository");
        this.tavily = Objects.requireNonNull(tavily, "tavily");
        this.recorder = Objects.requireNonNull(recorder, "recorder");
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.sanitizer = new SensitiveJsonSanitizer(objectMapper);
        this.defaultMaxResults = requireMaxResults(defaultMaxResults);
    }

    @Override
    public FunctionToolDefinition definition() {
        return DEFINITION;
    }

    @Override
    public ToolCallResult execute(
            ToolCallArguments arguments,
            ToolCallContext context) {
        ParsedArguments parsedArguments;
        try {
            parsedArguments = parseArguments(arguments);
        }
        catch (IllegalArgumentException exception) {
            return ToolCallResult.needClarification(
                    TOOL_NAME,
                    "Please provide a non-blank question, string keywords, and maxResults "
                            + "between 1 and 10: "
                            + exception.getMessage());
        }

        List<ComponentKnowledgeConfig> configurations;
        List<ComponentKnowledgeConfig> matches;
        try {
            configurations = List.copyOf(repository.findAllEnabled());
            matches = new ComponentMatcher(configurations)
                    .match(
                            parsedArguments.question(),
                            parsedArguments.componentHint(),
                            parsedArguments.keywords());
        }
        catch (RuntimeException exception) {
            return ToolCallResult.failed(
                    TOOL_NAME,
                    "Component evidence configuration is unavailable.");
        }
        if (matches.size() != 1) {
            return clarificationForMatches(matches, configurations);
        }

        ComponentKnowledgeConfig component = matches.get(0);
        TavilySearchRequest officialRequest;
        TavilySearchRequest communityRequest;
        try {
            officialRequest = new TavilySearchRequest(
                    joinTerms(
                            component.componentName(),
                            parsedArguments.question(),
                            parsedArguments.keywords()),
                    component.officialDomains(),
                    parsedArguments.maxResults());
            communityRequest = new TavilySearchRequest(
                    joinTerms(
                            parsedArguments.question(),
                            parsedArguments.keywords(),
                            component.stackOverflowTags()),
                    List.of("stackoverflow.com"),
                    parsedArguments.maxResults());
        }
        catch (RuntimeException exception) {
            return ToolCallResult.failed(
                    TOOL_NAME,
                    "Component evidence configuration is unavailable.");
        }

        SearchOutcome official = search(
                toolCallId(context),
                component,
                OFFICIAL_DOC,
                officialRequest,
                result -> qualifyOfficial(result, component));
        SearchOutcome community = search(
                toolCallId(context),
                component,
                STACK_OVERFLOW,
                communityRequest,
                this::qualifyStackOverflow);

        List<QualifiedEvidence> merged = mergeEvidence(official, community);
        if (merged.isEmpty()) {
            return ToolCallResult.failed(
                    TOOL_NAME,
                    noEvidenceMessage(official, community));
        }

        List<Map<String, Object>> errors = errors(official, community);
        int officialCount = countType(merged, OFFICIAL_DOC);
        int stackOverflowCount = countType(merged, STACK_OVERFLOW);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("componentCode", component.componentCode());
        payload.put("componentName", component.componentName());
        payload.put("evidenceCount", merged.size());
        payload.put("officialEvidenceCount", officialCount);
        payload.put("stackOverflowEvidenceCount", stackOverflowCount);
        payload.put("evidence", merged.stream().map(QualifiedEvidence::payload).toList());
        if (!errors.isEmpty()) {
            payload.put("searchErrors", errors);
        }
        return ToolCallResult.success(TOOL_NAME, payload, merged.size());
    }

    private ParsedArguments parseArguments(ToolCallArguments arguments) {
        if (arguments == null || arguments.json() == null || !arguments.json().isObject()) {
            throw new IllegalArgumentException("arguments must be a JSON object");
        }
        JsonNode root = arguments.json();
        String question = requiredText(root, "question");
        String componentHint = optionalText(root, "componentHint");
        List<String> keywords = stringList(root, "keywords");
        int maxResults = integer(root, "maxResults", defaultMaxResults);
        return new ParsedArguments(question, componentHint, keywords, maxResults);
    }

    private String requiredText(JsonNode root, String fieldName) {
        JsonNode value = root.get(fieldName);
        if (value == null || !value.isTextual() || value.textValue().isBlank()) {
            throw new IllegalArgumentException(fieldName + " must be a non-blank string");
        }
        return value.textValue().strip();
    }

    private String optionalText(JsonNode root, String fieldName) {
        JsonNode value = root.get(fieldName);
        if (value == null || value.isNull()) {
            return null;
        }
        if (!value.isTextual()) {
            throw new IllegalArgumentException(fieldName + " must be a string");
        }
        String text = value.textValue().strip();
        return text.isEmpty() ? null : text;
    }

    private List<String> stringList(JsonNode root, String fieldName) {
        JsonNode value = root.get(fieldName);
        if (value == null || value.isNull()) {
            return List.of();
        }
        if (!value.isArray()) {
            throw new IllegalArgumentException(fieldName + " must be an array of strings");
        }
        List<String> values = new ArrayList<>(value.size());
        for (JsonNode element : value) {
            if (!element.isTextual() || element.textValue().isBlank()) {
                throw new IllegalArgumentException(
                        fieldName + " must not contain blank or non-string values");
            }
            values.add(element.textValue().strip());
        }
        return List.copyOf(values);
    }

    private int integer(JsonNode root, String fieldName, int defaultValue) {
        JsonNode value = root.get(fieldName);
        if (value == null || value.isNull()) {
            return defaultValue;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt()) {
            throw new IllegalArgumentException(fieldName + " must be an integer");
        }
        return requireMaxResults(value.intValue());
    }

    private ToolCallResult clarificationForMatches(
            List<ComponentKnowledgeConfig> matches,
            List<ComponentKnowledgeConfig> configurations) {
        List<ComponentKnowledgeConfig> candidates =
                matches.isEmpty() ? configurations : matches;
        String names = candidates.stream()
                .map(configuration ->
                        configuration.componentName()
                                + " ("
                                + configuration.componentCode()
                                + ")")
                .distinct()
                .limit(12)
                .reduce((left, right) -> left + ", " + right)
                .orElse("none configured");
        String message = matches.isEmpty()
                ? "The component is unclear. Available component candidates: " + names
                : "Multiple component candidates matched. Please choose one: " + names;
        return ToolCallResult.needClarification(TOOL_NAME, message);
    }

    private UUID toolCallId(ToolCallContext context) {
        return context == null ? null : context.toolCallId();
    }

    private List<QualifiedEvidence> mergeEvidence(
            SearchOutcome official,
            SearchOutcome community) {
        LinkedHashMap<String, QualifiedEvidence> evidenceByKey = new LinkedHashMap<>();
        official.evidence().forEach(evidence ->
                evidenceByKey.putIfAbsent(evidence.dedupeKey(), evidence));
        community.evidence().forEach(evidence ->
                evidenceByKey.putIfAbsent(evidence.dedupeKey(), evidence));
        return List.copyOf(evidenceByKey.values());
    }

    private int countType(
            List<QualifiedEvidence> evidence,
            String type) {
        return (int) evidence.stream()
                .filter(item -> type.equals(item.type()))
                .count();
    }

    private List<Map<String, Object>> errors(SearchOutcome... outcomes) {
        List<Map<String, Object>> errors = new ArrayList<>(outcomes.length);
        for (SearchOutcome outcome : outcomes) {
            outcome.errors().stream()
                    .map(SearchError::payload)
                    .forEach(errors::add);
        }
        return List.copyOf(errors);
    }

    private String noEvidenceMessage(SearchOutcome... outcomes) {
        List<String> failures = new ArrayList<>(outcomes.length);
        for (SearchOutcome outcome : outcomes) {
            outcome.errors().stream()
                    .map(error -> error.route() + ":" + error.code())
                    .forEach(failures::add);
        }
        if (failures.isEmpty()) {
            return "No reliable evidence was found. No accepted results from "
                    + "OFFICIAL_DOC or STACK_OVERFLOW.";
        }
        return "No reliable evidence was found. Route failures: "
                + String.join(", ", failures)
                + ".";
    }

    private SearchOutcome search(
            UUID toolCallId,
            ComponentKnowledgeConfig component,
            String searchType,
            TavilySearchRequest request,
            Function<TavilySearchResult, Optional<QualifiedEvidence>> qualifier) {
        String rawRequestJson = rawRequestJson(request);
        SearchAttempt attempt = callAndQualify(request, qualifier);
        try {
            recordSearch(
                    toolCallId,
                    component,
                    searchType,
                    request.query(),
                    rawRequestJson,
                    attempt.rawResponseJson(),
                    attempt.evidence());
        }
        catch (RuntimeException exception) {
            List<SearchError> errors = new ArrayList<>(
                    routeErrors(searchType, attempt.errors()));
            errors.add(new SearchError(searchType, "AUDIT_FAILED", null));
            return new SearchOutcome(List.of(), errors);
        }
        return new SearchOutcome(
                attempt.evidence(),
                routeErrors(searchType, attempt.errors()));
    }

    private List<SearchError> routeErrors(
            String searchType,
            List<SearchError> errors) {
        return errors.stream()
                .map(error -> error.withRoute(searchType))
                .toList();
    }

    private SearchAttempt callAndQualify(
            TavilySearchRequest request,
            Function<TavilySearchResult, Optional<QualifiedEvidence>> qualifier) {
        try {
            TavilySearchResponse response = tavily.search(request);
            return new SearchAttempt(
                    qualifyAndDeduplicate(response.results(), qualifier),
                    response.rawResponseJson() == null
                            ? "{}"
                            : response.rawResponseJson(),
                    List.of());
        }
        catch (TavilySearchException exception) {
            return SearchAttempt.searchFailed(
                    exception.rawResponseJson(),
                    exception.statusCode());
        }
        catch (RuntimeException exception) {
            return SearchAttempt.searchFailed(null, null);
        }
    }

    private List<QualifiedEvidence> qualifyAndDeduplicate(
            List<TavilySearchResult> results,
            Function<TavilySearchResult, Optional<QualifiedEvidence>> qualifier) {
        LinkedHashMap<String, QualifiedEvidence> evidenceByUrl = new LinkedHashMap<>();
        results.stream()
                .map(qualifier)
                .flatMap(Optional::stream)
                .sorted(SCORE_ORDER)
                .forEach(evidence ->
                        evidenceByUrl.putIfAbsent(evidence.dedupeKey(), evidence));
        return List.copyOf(evidenceByUrl.values());
    }

    private Optional<QualifiedEvidence> qualifyOfficial(
            TavilySearchResult result,
            ComponentKnowledgeConfig component) {
        Optional<SafeUri> candidate = safeHttpsUri(result.url());
        if (candidate.isEmpty()
                || component.officialDomains().stream()
                        .noneMatch(domain ->
                                hostBelongsToDomain(candidate.get().host(), domain))) {
            return Optional.empty();
        }

        boolean allowedByEntry = component.officialEntryUrls().stream()
                .map(this::safeHttpsUri)
                .flatMap(Optional::stream)
                .anyMatch(entry -> officialEntryAllows(entry, candidate.get()));
        if (!allowedByEntry) {
            return Optional.empty();
        }
        return Optional.of(new QualifiedEvidence(
                OFFICIAL_DOC,
                result.title(),
                candidate.get().normalizedUrl(),
                candidate.get().dedupeKey(),
                result.content(),
                result.score()));
    }

    private Optional<QualifiedEvidence> qualifyStackOverflow(
            TavilySearchResult result) {
        return safeHttpsUri(result.url())
                .filter(this::isStackOverflowQuestion)
                .map(uri -> new QualifiedEvidence(
                        STACK_OVERFLOW,
                        result.title(),
                        uri.normalizedUrl(),
                        uri.dedupeKey(),
                        result.content(),
                        result.score()));
    }

    private boolean isStackOverflowQuestion(SafeUri uri) {
        if (!"stackoverflow.com".equals(uri.host())
                && !"www.stackoverflow.com".equals(uri.host())) {
            return false;
        }
        List<String> segments = uri.pathSegments();
        return segments.size() >= 2
                && "questions".equals(segments.get(0))
                && segments.get(1).matches("[1-9][0-9]*");
    }

    private Optional<SafeUri> safeHttpsUri(String value) {
        URI uri;
        try {
            uri = URI.create(value);
        }
        catch (IllegalArgumentException exception) {
            return Optional.empty();
        }
        if (!uri.isAbsolute()
                || uri.isOpaque()
                || uri.getUserInfo() != null
                || uri.getHost() == null
                || !"https".equalsIgnoreCase(uri.getScheme())) {
            return Optional.empty();
        }

        int port = uri.getPort();
        if (port != -1 && port != 443) {
            return Optional.empty();
        }
        String rawPath = uri.getRawPath() == null ? "" : uri.getRawPath();
        String loweredRawPath = rawPath.toLowerCase(Locale.ROOT);
        if (rawPath.indexOf('\\') >= 0
                || loweredRawPath.contains("%2e")
                || loweredRawPath.contains("%2f")
                || loweredRawPath.contains("%5c")
                || loweredRawPath.contains("%25")) {
            return Optional.empty();
        }

        List<String> segments = new ArrayList<>();
        String decodedPath = uri.getPath() == null ? "" : uri.getPath();
        for (String segment : decodedPath.split("/", -1)) {
            if (segment.isEmpty()) {
                continue;
            }
            if (".".equals(segment) || "..".equals(segment)) {
                return Optional.empty();
            }
            segments.add(segment);
        }
        String normalizedPath = segments.isEmpty()
                ? "/"
                : "/" + String.join("/", segments);
        boolean trailingSlash = rawPath.endsWith("/") && !segments.isEmpty();
        if (trailingSlash) {
            normalizedPath += "/";
        }

        String host = normalizeHost(uri.getHost());
        try {
            URI normalized = new URI(
                    "https",
                    null,
                    host,
                    -1,
                    normalizedPath,
                    null,
                    null);
            String dedupeKey = "https://" + host + normalizedPath;
            return Optional.of(new SafeUri(
                    host,
                    List.copyOf(segments),
                    trailingSlash,
                    normalized.toASCIIString(),
                    dedupeKey));
        }
        catch (URISyntaxException exception) {
            return Optional.empty();
        }
    }

    private boolean officialEntryAllows(SafeUri entry, SafeUri candidate) {
        if (!entry.host().equals(candidate.host())) {
            return false;
        }
        List<String> entrySegments = entry.pathSegments();
        List<String> candidateSegments = candidate.pathSegments();
        if (entrySegments.isEmpty()) {
            return true;
        }

        String lastEntrySegment = entrySegments.get(entrySegments.size() - 1);
        if (entry.trailingSlash()) {
            return startsWithSegments(candidateSegments, entrySegments);
        }
        if (lastEntrySegment.contains(".")) {
            List<String> parent = entrySegments.subList(0, entrySegments.size() - 1);
            return startsWithSegments(candidateSegments, parent);
        }
        return startsWithSegments(candidateSegments, entrySegments);
    }

    private boolean startsWithSegments(
            List<String> candidate,
            List<String> prefix) {
        return candidate.size() >= prefix.size()
                && candidate.subList(0, prefix.size()).equals(prefix);
    }

    private boolean hostBelongsToDomain(String host, String configuredDomain) {
        String domain = normalizeHost(configuredDomain);
        return host.equals(domain) || host.endsWith("." + domain);
    }

    private String normalizeHost(String host) {
        String normalized = host.strip().toLowerCase(Locale.ROOT);
        while (normalized.endsWith(".")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    private String rawRequestJson(TavilySearchRequest request) {
        ObjectNode body = objectMapper.createObjectNode();
        body.put("query", request.query());
        ArrayNode domains = body.putArray("include_domains");
        request.includeDomains().forEach(domains::add);
        body.put("max_results", request.maxResults());
        return body.toString();
    }

    private void recordSearch(
            UUID toolCallId,
            ComponentKnowledgeConfig component,
            String searchType,
            String query,
            String rawRequestJson,
            String rawResponseJson,
            List<QualifiedEvidence> evidence) {
        recorder.record(new EvidenceSearchRecord(
                toolCallId,
                component.componentCode(),
                searchType,
                sanitizer.sanitizePlainText(query),
                sanitizer.sanitize(rawRequestJson),
                sanitizer.sanitize(rawResponseJson),
                writeMatchedUrls(evidence)));
    }

    private String writeMatchedUrls(List<QualifiedEvidence> evidence) {
        try {
            return objectMapper.writeValueAsString(
                    evidence.stream().map(QualifiedEvidence::normalizedUrl).toList());
        }
        catch (JsonProcessingException exception) {
            throw new IllegalStateException(
                    "Could not serialize matched evidence URLs",
                    exception);
        }
    }

    private static int requireMaxResults(int value) {
        if (value < 1 || value > 10) {
            throw new IllegalArgumentException(
                    "maxResults must be between 1 and 10");
        }
        return value;
    }

    private static String joinTerms(Object... termGroups) {
        List<String> terms = new ArrayList<>();
        for (Object termGroup : termGroups) {
            if (termGroup instanceof String text && !text.isBlank()) {
                terms.add(text.strip());
            }
            else if (termGroup instanceof Iterable<?> iterable) {
                for (Object value : iterable) {
                    if (value instanceof String text && !text.isBlank()) {
                        terms.add(text.strip());
                    }
                }
            }
        }
        return String.join(" ", terms);
    }

    private record ParsedArguments(
            String question,
            String componentHint,
            List<String> keywords,
            int maxResults) {
    }

    private record SearchOutcome(
            List<QualifiedEvidence> evidence,
            List<SearchError> errors) {

        private SearchOutcome {
            evidence = List.copyOf(evidence);
            errors = List.copyOf(errors);
        }
    }

    private record SearchAttempt(
            List<QualifiedEvidence> evidence,
            String rawResponseJson,
            List<SearchError> errors) {

        private SearchAttempt {
            evidence = List.copyOf(evidence);
            rawResponseJson = rawResponseJson == null ? "{}" : rawResponseJson;
            errors = List.copyOf(errors);
        }

        private static SearchAttempt searchFailed(
                String rawResponseJson,
                Integer statusCode) {
            return new SearchAttempt(
                    List.of(),
                    rawResponseJson,
                    List.of(new SearchError(
                            null,
                            "SEARCH_FAILED",
                            statusCode)));
        }
    }

    private record SearchError(
            String route,
            String code,
            Integer httpStatusCode) {

        private Map<String, Object> payload() {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("route", route);
            payload.put("code", code);
            if (httpStatusCode != null) {
                payload.put("httpStatusCode", httpStatusCode);
            }
            return payload;
        }

        private SearchError withRoute(String route) {
            return new SearchError(route, code, httpStatusCode);
        }
    }

    private record QualifiedEvidence(
            String type,
            String title,
            String normalizedUrl,
            String dedupeKey,
            String content,
            double score) {

        private Map<String, Object> payload() {
            Map<String, Object> value = new LinkedHashMap<>();
            value.put("type", type);
            value.put("title", title);
            value.put("url", normalizedUrl);
            value.put("content", content);
            value.put("score", score);
            return value;
        }
    }

    private record SafeUri(
            String host,
            List<String> pathSegments,
            boolean trailingSlash,
            String normalizedUrl,
            String dedupeKey) {
    }
}
