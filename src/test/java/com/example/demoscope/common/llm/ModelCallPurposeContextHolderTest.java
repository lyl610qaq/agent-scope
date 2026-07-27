package com.example.demoscope.common.llm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ModelCallPurposeContextHolderTest {

    @Test
    void defaultsToUnspecified() {
        assertEquals(ModelCallPurpose.UNSPECIFIED, ModelCallPurposeContextHolder.current());
    }

    @Test
    void restoresPurposeAcrossNestedScopes() {
        ModelCallPurposeContextHolder.runWithPurpose(ModelCallPurpose.CHAT_RESPONSE, () -> {
            assertEquals(ModelCallPurpose.CHAT_RESPONSE, ModelCallPurposeContextHolder.current());

            ModelCallPurpose nestedPurpose = ModelCallPurposeContextHolder.callWithPurpose(
                    ModelCallPurpose.LONG_TERM_MEMORY_EXTRACTION,
                    ModelCallPurposeContextHolder::current);

            assertEquals(ModelCallPurpose.LONG_TERM_MEMORY_EXTRACTION, nestedPurpose);
            assertEquals(ModelCallPurpose.CHAT_RESPONSE, ModelCallPurposeContextHolder.current());
        });

        assertEquals(ModelCallPurpose.UNSPECIFIED, ModelCallPurposeContextHolder.current());
    }

    @Test
    void restoresPurposeAfterScopedActionThrows() {
        assertThrows(IllegalStateException.class, () ->
                ModelCallPurposeContextHolder.runWithPurpose(ModelCallPurpose.INTERVIEW, () -> {
                    assertEquals(ModelCallPurpose.INTERVIEW, ModelCallPurposeContextHolder.current());
                    throw new IllegalStateException("boom");
                }));

        assertEquals(ModelCallPurpose.UNSPECIFIED, ModelCallPurposeContextHolder.current());
    }
}
