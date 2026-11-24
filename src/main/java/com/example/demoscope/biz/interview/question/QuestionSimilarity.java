package com.example.demoscope.biz.interview.question;

import com.example.demoscope.common.embedding.EmbeddingClient;
import com.example.demoscope.config.interview.QuestionReviewProperties;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Supplies comparison data only; semantic acceptance belongs to the review stage. */
public final class QuestionSimilarity {
    private final EmbeddingClient embeddingClient;
    private final int topK;
    private final int maxLength;
    private final int maxRejected;
    private final List<String> technicalExamples;
    private final List<String> nonTechnicalExamples;

    public QuestionSimilarity(EmbeddingClient embeddingClient, QuestionReviewProperties properties) {
        this.embeddingClient = Objects.requireNonNull(embeddingClient, "embeddingClient");
        Objects.requireNonNull(properties, "properties").validate();
        topK = properties.getSemanticTopK();
        maxLength = properties.getMaxLength();
        maxRejected = properties.getMaxAttempts();
        technicalExamples = List.copyOf(properties.getTechnicalExamples());
        nonTechnicalExamples = List.copyOf(properties.getNonTechnicalExamples());
    }

    public Result compare(String candidate, List<String> history, List<String> rejected,
            Map<String, float[]> requestCache) {
        requireText(candidate);
        List<String> historyCopy = boundedTexts(history, 15);
        List<String> rejectedCopy = boundedTexts(rejected, maxRejected);
        Objects.requireNonNull(requestCache, "requestCache");
        var combined = new LinkedHashSet<>(historyCopy);
        combined.addAll(rejectedCopy);
        List<String> historyForReview = List.copyOf(combined);
        if (historyForReview.isEmpty() && technicalExamples.isEmpty() && nonTechnicalExamples.isEmpty()) {
            return new Result(List.of(), historyForReview, List.of(), List.of(), false);
        }
        try {
            float[] candidateVector = vector(candidate, requestCache);
            List<String> ranked = rank(candidateVector, historyForReview, requestCache);
            List<String> technical = rank(candidateVector, technicalExamples, requestCache);
            List<String> nonTechnical = rank(candidateVector, nonTechnicalExamples, requestCache);
            return new Result(ranked, historyForReview, technical, nonTechnical, false);
        } catch (RuntimeException exception) {
            // Missing comparisons must remain visible; no partial ranking implies approval.
            return new Result(List.of(), historyForReview, List.of(), List.of(), true);
        }
    }

    private List<String> rank(float[] candidate, List<String> texts, Map<String, float[]> cache) {
        var scored = new ArrayList<Scored>();
        for (String text : new LinkedHashSet<>(texts)) {
            float[] other = vector(text, cache);
            if (candidate.length != other.length) {
                throw new IllegalArgumentException("embedding dimensions do not match");
            }
            double dot = 0;
            for (int i = 0; i < candidate.length; i++) {
                dot += (double) candidate[i] * other[i];
            }
            double similarity = dot / (Math.sqrt(normSquared(candidate)) * Math.sqrt(normSquared(other)));
            if (!Double.isFinite(similarity)) {
                throw new IllegalArgumentException("embedding similarity must be finite");
            }
            scored.add(new Scored(text, similarity));
        }
        return scored.stream().sorted(Comparator.comparingDouble(Scored::score).reversed())
                .limit(topK).map(Scored::text).toList();
    }

    private float[] vector(String text, Map<String, float[]> cache) {
        String key = QuestionRuleValidator.normalize(text);
        float[] existing = cache.get(key);
        if (existing != null) {
            float[] copied = existing.clone();
            normSquared(copied);
            return copied;
        }
        float[] raw = embeddingClient.embed(key);
        if (raw == null) {
            throw new IllegalArgumentException("embedding must not be null");
        }
        float[] copied = raw.clone();
        normSquared(copied);
        cache.put(key, copied.clone());
        return copied;
    }

    private static double normSquared(float[] vector) {
        if (vector.length == 0 || vector.length > 65_536) {
            throw new IllegalArgumentException("embedding dimension is outside its permitted range");
        }
        double result = 0;
        for (float coordinate : vector) {
            if (!Float.isFinite(coordinate)) {
                throw new IllegalArgumentException("embedding coordinates must be finite");
            }
            result += (double) coordinate * coordinate;
        }
        if (result == 0) {
            throw new IllegalArgumentException("embedding must be non-zero");
        }
        return result;
    }

    private List<String> boundedTexts(List<String> texts, int limit) {
        Objects.requireNonNull(texts, "texts");
        if (texts.size() > limit) {
            throw new IllegalArgumentException("comparison input exceeds its item limit");
        }
        texts.forEach(this::requireText);
        return List.copyOf(texts);
    }

    private void requireText(String text) {
        if (text == null || text.isBlank() || text.codePointCount(0, text.length()) > maxLength) {
            throw new IllegalArgumentException("comparison text must be bounded and non-blank");
        }
    }

    private record Scored(String text, double score) {}

    public record Result(List<String> ranked, List<String> historyForReview,
            List<String> technicalExamples, List<String> nonTechnicalExamples, boolean degraded) {
        public Result {
            ranked = List.copyOf(ranked);
            historyForReview = List.copyOf(historyForReview);
            technicalExamples = List.copyOf(technicalExamples);
            nonTechnicalExamples = List.copyOf(nonTechnicalExamples);
        }
    }
}
