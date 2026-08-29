package com.example.demoscope;

import com.example.demoscope.biz.auth.CurrentUserProvider;
import com.example.demoscope.biz.evidence.EvidenceAnalysisPipeline;
import com.example.demoscope.domain.rag.RetrievalSettings;
import com.example.demoscope.service.user.UserAuthService;
import com.example.demoscope.testsupport.TestRedissonConfig;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

@SpringBootTest(properties = {
        "agentscope.openai.api-key=test-key",
        "agentscope.embedding.api-key=test-embedding-key",
        "agentscope.interview.enabled=false",
        "agentscope.user.enabled=true",
        "agentscope.auth.enabled=true"
})
@Import(TestRedissonConfig.class)
class DemoScopeApplicationTests {

    @Autowired
    @Qualifier("knowledgeRetrievalSettings")
    private RetrievalSettings knowledgeSettings;

    @Autowired
    @Qualifier("longTermMemoryRetrievalSettings")
    private RetrievalSettings longTermMemorySettings;

    @Autowired
    private UserAuthService userAuthService;

    @Autowired
    private CurrentUserProvider currentUserProvider;

    @Autowired
    private EvidenceAnalysisPipeline evidenceAnalysisPipeline;

    @MockitoBean
    private JdbcOperations jdbcOperations;

    @Test
    void contextLoads() {
        assertNotNull(userAuthService);
        assertNotNull(currentUserProvider);
        assertNotNull(evidenceAnalysisPipeline);
    }

    @Test
    void usesLayeredRetrievalDefaults() {
        assertEquals(new RetrievalSettings(30, 6, 0.70), knowledgeSettings);
        assertEquals(new RetrievalSettings(20, 5, 0.72), longTermMemorySettings);
    }
}
