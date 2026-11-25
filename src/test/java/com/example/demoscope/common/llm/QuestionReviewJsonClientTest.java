package com.example.demoscope.common.llm;

import static org.assertj.core.api.Assertions.*;
import com.example.demoscope.domain.interview.*;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;

class QuestionReviewJsonClientTest {
    public record Reply(String value) {}
    public record Flag(boolean value) {}
    public record Decision(QuestionReviewResult.Verdict verdict) {}
    @Test void rejectsScalarCoercionAndNumericEnums() {
        for (String raw : new String[]{"{\"value\":1}", "{\"value\":true}"}) {
            assertThatThrownBy(() -> new QuestionReviewJsonClient((s,u,t) -> raw).call("s", "u", Reply.class,
                    new QuestionReviewBudget(Duration.ofSeconds(1), System::nanoTime)))
                    .isInstanceOf(QuestionReviewFailure.class);
        }
        assertThatThrownBy(() -> new QuestionReviewJsonClient((s,u,t) -> "{\"value\":\"true\"}")
                .call("s", "u", Flag.class, new QuestionReviewBudget(Duration.ofSeconds(1), System::nanoTime)))
                .isInstanceOf(QuestionReviewFailure.class);
        assertThatThrownBy(() -> new QuestionReviewJsonClient((s,u,t) -> "{\"verdict\":0}")
                .call("s", "u", Decision.class, new QuestionReviewBudget(Duration.ofSeconds(1), System::nanoTime)))
                .isInstanceOf(QuestionReviewFailure.class);
    }
    @Test void strictJsonRejectsMissingNullDuplicateUnknownAndTrailingData() {
        for (String json : new String[]{"", "null", "[]", "{}", "{\"value\":null}",
                "{\"value\":\"a\",\"value\":\"b\"}", "{\"value\":\"a\",\"extra\":1}",
                "{\"value\":\"a\"} {}", "```json\n{}\n```"}) {
            var client = new QuestionReviewJsonClient((s,u,t) -> json);
            assertThatThrownBy(() -> client.call("system", "data", Reply.class,
                    new QuestionReviewBudget(Duration.ofSeconds(1), System::nanoTime)))
                    .as(json).isInstanceOf(QuestionReviewFailure.class);
        }
    }
    @Test void passesRemainingDeadlineAndPreservesPurposeAndTokenContext() {
        var nanos = new AtomicLong();
        var duration = new AtomicReference<Duration>();
        var client = new QuestionReviewJsonClient((s,u,t) -> {
            duration.set(t);
            assertThat(ModelCallPurposeContextHolder.current()).isEqualTo(ModelCallPurpose.INTERVIEW);
            assertThat(TokenUsageContextHolder.current().userId()).isEqualTo("u");
            return "{\"value\":\"ok\"}";
        });
        var budget = new QuestionReviewBudget(Duration.ofSeconds(2), nanos::get);
        nanos.set(1_000_000_000);
        var reply = TokenUsageContextHolder.callWithContext(new TokenUsageContext("u", null, "INTERVIEW", "i"),
                () -> client.call("system", "data", Reply.class, budget));
        assertThat(reply.value()).isEqualTo("ok");
        assertThat(duration.get()).isEqualTo(Duration.ofSeconds(1));
    }
    @Test void neverCallsExpiredModelAndRejectsLateResponse() {
        var nanos = new AtomicLong();
        var budget = new QuestionReviewBudget(Duration.ofSeconds(1), nanos::get);
        var client = new QuestionReviewJsonClient((s,u,t) -> {
            nanos.set(1_000_000_000);
            return "{\"value\":\"late\"}";
        });
        assertThatThrownBy(() -> client.call("s", "u", Reply.class, budget))
                .isInstanceOf(QuestionReviewFailure.class);
        assertThatThrownBy(() -> client.call("s", "u", Reply.class, budget))
                .isInstanceOf(QuestionReviewFailure.class);
    }
}
