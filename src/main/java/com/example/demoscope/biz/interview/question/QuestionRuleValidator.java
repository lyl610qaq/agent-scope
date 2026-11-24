package com.example.demoscope.biz.interview.question;

import com.example.demoscope.config.interview.QuestionReviewProperties;
import com.example.demoscope.constant.interview.QuestionReviewCode;
import com.example.demoscope.domain.interview.InterviewAiContracts.GeneratedQuestion;
import com.example.demoscope.domain.interview.QuestionReviewRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import com.google.re2j.Pattern;
import java.util.stream.Stream;

/** Reports hard failures only; an empty result is not technical or quality approval. */
public final class QuestionRuleValidator {
    private final int minLength;
    private final int maxLength;
    private final int maxRejected;
    private final Set<String> allowedTags;
    private final List<Pattern> blockedPatterns;

    public QuestionRuleValidator(QuestionReviewProperties properties) {
        Objects.requireNonNull(properties, "properties").validate();
        minLength = properties.getMinLength();
        maxLength = properties.getMaxLength();
        maxRejected = properties.getMaxAttempts();
        allowedTags = Set.copyOf(properties.getAllowedTags());
        blockedPatterns = properties.compiledPatterns();
    }

    public List<QuestionReviewCode> check(QuestionReviewRequest request,
            GeneratedQuestion candidate, List<String> rejected) {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(rejected, "rejected");
        if (rejected.size() > maxRejected) {
            throw new IllegalArgumentException("rejected input exceeds its item limit");
        }
        rejected.forEach(this::requireComparisonText);
        request.snapshot().questions().forEach(question -> requireComparisonText(question.text()));
        List<String> rejectedCopy = List.copyOf(rejected);
        if (candidate == null) {
            return List.of(QuestionReviewCode.INVALID_SHAPE);
        }
        if (!bounded(candidate.question())) {
            return List.of(QuestionReviewCode.INVALID_SHAPE);
        }
        String text = normalize(candidate.question());
        if (text.codePointCount(0, text.length()) < minLength
                || candidate.question().codePointCount(0, candidate.question().length()) > maxLength) {
            return List.of(QuestionReviewCode.INVALID_SHAPE);
        }
        var failures = new ArrayList<QuestionReviewCode>();
        if (candidate.skillTags().isEmpty() || !allowedTags.containsAll(candidate.skillTags())) {
            failures.add(QuestionReviewCode.TAG_NOT_ALLOWED);
        }
        if (blockedPatterns.stream().anyMatch(pattern -> pattern.matcher(text).find())) {
            failures.add(QuestionReviewCode.PATTERN_MATCH);
        }
        byte[] hash = digest(text);
        boolean duplicate = Stream.concat(
                request.snapshot().questions().stream().map(question -> question.text()),
                rejectedCopy.stream()).map(QuestionRuleValidator::normalize)
                .anyMatch(previous -> Arrays.equals(hash, digest(previous)) && text.equals(previous));
        if (duplicate) {
            failures.add(QuestionReviewCode.EXACT_DUPLICATE);
        }
        return List.copyOf(failures);
    }

    static String normalize(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n').strip();
    }

    private boolean bounded(String text) {
        return text != null && text.length() <= 2L * maxLength
                && text.codePointCount(0, text.length()) <= maxLength;
    }

    private void requireComparisonText(String text) {
        if (!bounded(text) || text.isBlank()) {
            throw new IllegalArgumentException("comparison text must be bounded and non-blank");
        }
    }

    private static byte[] digest(String text) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable", exception);
        }
    }
}
