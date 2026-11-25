package com.example.demoscope.common.llm;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import com.example.demoscope.domain.interview.QuestionReviewBudget;
import java.net.http.*;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class QuestionReviewModelTimeoutTest {
    @Test void sendsNoToolsAndUsesTheRemainingRequestTimeout() throws Exception {
        var http = mock(HttpClient.class);
        @SuppressWarnings("unchecked") HttpResponse<String> response = mock(HttpResponse.class);
        when(response.statusCode()).thenReturn(200);
        when(response.body()).thenReturn("{\"id\":\"chatcmpl-test\",\"choices\":[{\"message\":{\"content\":\"ok\"}}]}");
        when(http.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(response);
        var model = new AgentScopeChatTextModel("key", "model", "http://localhost:12345/v1",
                new OpenAiRequestLogger(), http);
        var nanos = new AtomicLong();
        var budget = new QuestionReviewBudget(Duration.ofSeconds(3), nanos::get);
        nanos.set(1_000_000_000);
        assertThat(QuestionReviewBudgetContext.call(budget,
                () -> model.generate("system", "data", budget.remaining()))).isEqualTo("ok");
        var request = ArgumentCaptor.forClass(HttpRequest.class);
        verify(http).send(request.capture(), any(HttpResponse.BodyHandler.class));
        assertThat(request.getValue().timeout()).contains(Duration.ofSeconds(2));
    }
}
