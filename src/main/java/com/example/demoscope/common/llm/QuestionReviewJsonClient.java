package com.example.demoscope.common.llm;

import com.example.demoscope.constant.interview.QuestionReviewCode;
import com.example.demoscope.domain.interview.QuestionReviewBudget;
import com.example.demoscope.domain.interview.QuestionReviewFailure;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import java.time.Duration;
import java.util.Objects;

public final class QuestionReviewJsonClient {
    @FunctionalInterface public interface TextCall {
        String generate(String system, String input, Duration timeout);
    }
    private final TextCall model;
    private final ObjectMapper json = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_CREATOR_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NUMBERS_FOR_ENUMS)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();
    public QuestionReviewJsonClient(TextCall model) {
        this.model = Objects.requireNonNull(model);
        for (var shape : new CoercionInputShape[]{CoercionInputShape.Integer, CoercionInputShape.Float,
                CoercionInputShape.Boolean})
            json.coercionConfigFor(LogicalType.Textual).setCoercion(shape, CoercionAction.Fail);
    }
    public <T> T call(String system, String input, Class<T> type, QuestionReviewBudget budget) {
        return ModelCallPurposeContextHolder.callWithPurpose(ModelCallPurpose.INTERVIEW, () ->
                QuestionReviewBudgetContext.call(budget, () -> {
                    String raw = model.generate(system, input, budget.remaining());
                    budget.requireOpen();
                    if (raw == null || raw.length() > 131_072)
                        throw new QuestionReviewFailure(QuestionReviewCode.INVALID_REVIEW);
                    try {
                        var tree = json.readTree(raw);
                        if (tree == null || !tree.isObject())
                            throw new QuestionReviewFailure(QuestionReviewCode.INVALID_REVIEW);
                        return json.readValue(raw, type);
                    } catch (java.io.IOException | IllegalArgumentException ex) {
                        throw new QuestionReviewFailure(QuestionReviewCode.INVALID_REVIEW);
                    }
                }));
    }
}
