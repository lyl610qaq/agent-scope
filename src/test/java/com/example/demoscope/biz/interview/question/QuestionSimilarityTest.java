package com.example.demoscope.biz.interview.question;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.demoscope.config.interview.QuestionReviewProperties;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class QuestionSimilarityTest {
    private static final String CANDIDATE = "Explain HashMap resizing";
    private static final String FIRST = "Explain how a HashMap grows";
    private static final String SECOND = "Analyze HashMap concurrency";
    private static final String THIRD = "Explain JVM memory layout";

    @Test
    void ranksStableTopKButKeepsAllHistoryAndRejectedDraftsForReview() {
        var properties = new QuestionReviewProperties();
        properties.setSemanticTopK(2);
        var vectors = Map.of(CANDIDATE, new float[] {1, 0}, FIRST, new float[] {1, 0},
                SECOND, new float[] {1, 0}, THIRD, new float[] {0, 1});
        var similarity = new QuestionSimilarity(vectors::get, properties);
        var result = similarity.compare(CANDIDATE, List.of(FIRST, SECOND, THIRD),
                List.of("A rejected candidate"), new HashMap<>());
        // Missing rejected vector must not be hidden as a successful semantic review.
        assertThat(result.degraded()).isTrue();
        assertThat(result.historyForReview()).containsExactly(FIRST, SECOND, THIRD, "A rejected candidate");
        var complete = similarity.compare(CANDIDATE, List.of(FIRST, SECOND, THIRD),
                List.of(), new HashMap<>());
        assertThat(complete.ranked()).containsExactly(FIRST, SECOND);
        assertThat(complete.historyForReview()).containsExactly(FIRST, SECOND, THIRD);
        assertThat(complete.degraded()).isFalse();
    }

    @Test
    void reusesOnlyTheSuppliedRequestCacheAndCopiesProviderVectors() {
        var calls = new AtomicInteger();
        var providerVector = new float[] {1, 0};
        var similarity = new QuestionSimilarity(text -> {
            calls.incrementAndGet();
            return providerVector;
        }, new QuestionReviewProperties());
        var cache = new HashMap<String, float[]>();
        similarity.compare(CANDIDATE, List.of(FIRST, FIRST), List.of(), cache);
        assertThat(calls).hasValue(2);
        providerVector[0] = Float.NaN;
        assertThat(similarity.compare(CANDIDATE, List.of(FIRST), List.of(), cache).degraded()).isFalse();
        assertThat(calls).hasValue(2);
        similarity.compare(CANDIDATE, List.of(FIRST), List.of(), new HashMap<>());
        assertThat(calls).hasValue(3);
    }

    @Test
    void ranksTechnicalAndNonTechnicalExamplesSeparatelyFromHistoricalQuestions() {
        var properties = new QuestionReviewProperties();
        properties.setSemanticTopK(1);
        properties.setTechnicalExamples(List.of(FIRST, THIRD));
        properties.setNonTechnicalExamples(List.of("Do you like Spring", "What is your favorite color"));
        var vectors = Map.of(CANDIDATE, new float[] {1, 0}, FIRST, new float[] {1, 0},
                THIRD, new float[] {0, 1}, "Do you like Spring", new float[] {1, 0},
                "What is your favorite color", new float[] {0, 1});
        var result = new QuestionSimilarity(vectors::get, properties).compare(
                CANDIDATE, List.of(), List.of(), new HashMap<>());
        assertThat(result.ranked()).isEmpty();
        assertThat(result.historyForReview()).isEmpty();
        assertThat(result.technicalExamples()).containsExactly(FIRST);
        assertThat(result.nonTechnicalExamples()).containsExactly("Do you like Spring");
        assertThat(result.degraded()).isFalse();
    }

    @Test
    void skipsEmbeddingWhenThereAreNoComparisonObjects() {
        var similarity = new QuestionSimilarity(text -> {
            throw new AssertionError("Embedding must not be called");
        }, new QuestionReviewProperties());
        var result = similarity.compare(CANDIDATE, List.of(), List.of(), new HashMap<>());
        assertThat(result.degraded()).isFalse();
        assertThat(result.ranked()).isEmpty();
    }

    @Test
    void degradesInvalidVectorsInsteadOfSkippingIndividualComparisonTargets() {
        List<float[]> invalidVectors = new ArrayList<>();
        invalidVectors.add(null);
        invalidVectors.add(new float[0]);
        invalidVectors.add(new float[] {0, 0});
        invalidVectors.add(new float[] {1, 0, 0});
        invalidVectors.add(new float[] {Float.NaN, 0});
        invalidVectors.add(new float[] {Float.POSITIVE_INFINITY, 0});
        for (float[] invalid : invalidVectors) {
            var similarity = new QuestionSimilarity(text ->
                    text.equals(CANDIDATE) ? new float[] {1, 0} : invalid,
                    new QuestionReviewProperties());
            var result = similarity.compare(CANDIDATE, List.of(FIRST), List.of(SECOND), new HashMap<>());
            assertThat(result.degraded()).isTrue();
            assertThat(result.ranked()).isEmpty();
            assertThat(result.technicalExamples()).isEmpty();
            assertThat(result.nonTechnicalExamples()).isEmpty();
            assertThat(result.historyForReview()).containsExactly(FIRST, SECOND);
        }
    }

    @Test
    void degradesProviderFailureAndInvalidCachedVectorsWithoutLeakingAnApproval() {
        var similarity = new QuestionSimilarity(text -> {
            throw new IllegalStateException("Provider unavailable");
        }, new QuestionReviewProperties());
        assertThat(similarity.compare(CANDIDATE, List.of(FIRST), List.of(), new HashMap<>()).degraded()).isTrue();
        var cache = new HashMap<String, float[]>();
        cache.put(CANDIDATE, new float[] {1, 0});
        cache.put(FIRST, new float[] {Float.NaN, 0});
        var result = similarity.compare(CANDIDATE, List.of(FIRST), List.of(), cache);
        assertThat(result.degraded()).isTrue();
        assertThat(result.historyForReview()).containsExactly(FIRST);
    }

    @Test
    void handlesVeryLargeAndVerySmallFiniteCoordinatesWithoutFloatOverflow() {
        for (float coordinate : new float[] {Float.MAX_VALUE, Float.MIN_VALUE}) {
            var similarity = new QuestionSimilarity(text -> text.equals(THIRD)
                    ? new float[] {-coordinate, 0} : new float[] {coordinate, 0},
                    new QuestionReviewProperties());
            var result = similarity.compare(CANDIDATE, List.of(THIRD, FIRST), List.of(), new HashMap<>());
            assertThat(result.degraded()).isFalse();
            assertThat(result.ranked()).containsExactly(FIRST, THIRD);
        }
    }

    @Test
    void validatesBoundsFreezesConfigurationAndReturnsImmutableLists() {
        var properties = new QuestionReviewProperties();
        properties.setSemanticTopK(1);
        var similarity = new QuestionSimilarity(text -> new float[] {1, 0}, properties);
        properties.setSemanticTopK(3);
        properties.setTechnicalExamples(List.of("A later changed policy"));
        var result = similarity.compare(CANDIDATE, List.of(FIRST, SECOND), List.of(), new HashMap<>());
        assertThat(result.ranked()).containsExactly(FIRST);
        assertThat(result.technicalExamples()).isEmpty();
        assertThatThrownBy(() -> result.historyForReview().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> similarity.compare(CANDIDATE, List.of(FIRST.repeat(1000)),
                List.of(), new HashMap<>())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> similarity.compare(CANDIDATE, java.util.Collections.nCopies(16, FIRST),
                List.of(), new HashMap<>())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> similarity.compare(CANDIDATE, List.of(),
                java.util.Collections.nCopies(4, SECOND), new HashMap<>()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
