package com.example.demoscope.biz.evidence;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class ComponentMatcher {

    private static final Comparator<ComponentKnowledgeConfig> RESULT_ORDER =
            Comparator.comparingInt(ComponentKnowledgeConfig::priority)
                    .reversed()
                    .thenComparing(ComponentKnowledgeConfig::componentCode);

    private final List<Candidate> candidates;

    public ComponentMatcher(List<ComponentKnowledgeConfig> configurations) {
        Objects.requireNonNull(configurations, "configurations");
        this.candidates = configurations.stream()
                .map(configuration -> new Candidate(
                        Objects.requireNonNull(configuration, "configuration"),
                        matchTerms(configuration)))
                .toList();
    }

    public List<ComponentKnowledgeConfig> match(
            String question,
            String componentHint,
            List<String> keywords) {
        List<String> ordinaryInputs = new ArrayList<>();
        addNonBlank(ordinaryInputs, question);
        if (keywords != null) {
            keywords.forEach(keyword -> addNonBlank(ordinaryInputs, keyword));
        }

        List<MatchedCandidate> hintMatches = matchCandidates(
                componentHint == null ? List.of() : List.of(componentHint));
        List<MatchedCandidate> matches = hintMatches.isEmpty()
                ? matchCandidates(ordinaryInputs)
                : hintMatches;
        return matches.stream()
                .filter(match -> !isFullyCovered(match, matches))
                .map(match -> match.candidate().configuration())
                .sorted(RESULT_ORDER)
                .toList();
    }

    private List<MatchedCandidate> matchCandidates(List<String> inputs) {
        List<MatchedCandidate> matches = new ArrayList<>();
        for (Candidate candidate : candidates) {
            if (!candidate.configuration().enabled()) {
                continue;
            }
            List<MatchSpan> spans = findSpans(candidate.terms(), inputs);
            if (!spans.isEmpty()) {
                matches.add(new MatchedCandidate(candidate, spans));
            }
        }
        return List.copyOf(matches);
    }

    private static List<MatchSpan> findSpans(
            List<MatchTerm> terms,
            List<String> inputs) {
        Map<SpanKey, MatchSpan> spans = new LinkedHashMap<>();
        for (int inputIndex = 0; inputIndex < inputs.size(); inputIndex++) {
            String input = inputs.get(inputIndex);
            if (input == null || input.isBlank()) {
                continue;
            }
            String normalizedInput = normalize(input);
            for (MatchTerm term : terms) {
                Matcher matcher = term.pattern().matcher(normalizedInput);
                while (matcher.find()) {
                    MatchSpan span = new MatchSpan(
                            inputIndex,
                            matcher.start(),
                            matcher.end(),
                            term.specificity());
                    SpanKey key = new SpanKey(
                            span.inputIndex(),
                            span.start(),
                            span.end());
                    spans.merge(
                            key,
                            span,
                            (existing, replacement) ->
                                    existing.specificity() >= replacement.specificity()
                                            ? existing
                                            : replacement);
                }
            }
        }
        return List.copyOf(spans.values());
    }

    private static boolean isFullyCovered(
            MatchedCandidate match,
            List<MatchedCandidate> allMatches) {
        return match.spans().stream().allMatch(span ->
                allMatches.stream()
                        .filter(other -> other != match)
                        .flatMap(other -> other.spans().stream())
                        .anyMatch(otherSpan -> moreSpecificCover(otherSpan, span)));
    }

    private static boolean moreSpecificCover(
            MatchSpan covering,
            MatchSpan covered) {
        if (covering.inputIndex() != covered.inputIndex()
                || covering.start() > covered.start()
                || covering.end() < covered.end()) {
            return false;
        }
        int coveringLength = covering.end() - covering.start();
        int coveredLength = covered.end() - covered.start();
        return coveringLength > coveredLength
                || covering.specificity() > covered.specificity();
    }

    private static List<MatchTerm> matchTerms(ComponentKnowledgeConfig configuration) {
        Map<String, Integer> weightedTerms = new LinkedHashMap<>();
        addTerm(weightedTerms, configuration.componentCode(), 400);
        addTerm(weightedTerms, configuration.componentName(), 300);
        configuration.aliases().forEach(alias -> addTerm(weightedTerms, alias, 200));
        configuration.backendKeywords()
                .forEach(keyword -> addTerm(weightedTerms, keyword, 100));
        return weightedTerms.entrySet().stream()
                .map(entry -> new MatchTerm(
                        boundaryPattern(entry.getKey()),
                        entry.getValue() + entry.getKey().length()))
                .toList();
    }

    private static void addTerm(
            Map<String, Integer> weightedTerms,
            String value,
            int weight) {
        String normalized = normalize(value);
        if (normalized.codePointCount(0, normalized.length()) == 1) {
            return;
        }
        weightedTerms.merge(normalized, weight, Math::max);
    }

    private static Pattern boundaryPattern(String normalizedTerm) {
        return Pattern.compile(
                "(?<![A-Za-z0-9])"
                        + Pattern.quote(normalizedTerm)
                        + "(?![A-Za-z0-9])");
    }

    private static String normalize(String value) {
        return value.strip()
                .replaceAll("\\s+", " ")
                .toLowerCase(Locale.ROOT);
    }

    private static void addNonBlank(List<String> inputs, String input) {
        if (input != null && !input.isBlank()) {
            inputs.add(input);
        }
    }

    private record Candidate(
            ComponentKnowledgeConfig configuration,
            List<MatchTerm> terms) {
    }

    private record MatchTerm(Pattern pattern, int specificity) {
    }

    private record MatchedCandidate(
            Candidate candidate,
            List<MatchSpan> spans) {
    }

    private record MatchSpan(
            int inputIndex,
            int start,
            int end,
            int specificity) {
    }

    private record SpanKey(int inputIndex, int start, int end) {
    }
}
