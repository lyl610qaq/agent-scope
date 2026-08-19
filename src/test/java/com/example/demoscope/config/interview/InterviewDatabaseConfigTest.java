package com.example.demoscope.config.interview;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionOperations;

class InterviewDatabaseConfigTest {

    @Test
    void contributesOnlyInterviewSpecificDatabaseBeans() {
        assertFalse(Arrays.stream(InterviewDatabaseConfig.class.getDeclaredMethods())
                .anyMatch(method -> method.getReturnType() == JdbcOperations.class
                        || method.getReturnType() == JdbcTemplate.class
                        || method.getReturnType() == TransactionOperations.class
                        || method.getReturnType().getName().equals("javax.sql.DataSource")));
    }

    @Test
    void schemaContainsInterviewConstraints() throws Exception {
        String sql = Files.readString(
                Path.of("src/main/resources/interview-schema.sql"));

        assertTrue(sql.contains("interview_session_one_active_user_idx"));
        assertTrue(sql.contains("follow_up_number between 0 and 2"));
        assertTrue(sql.contains("unique (question_id)"));
    }
}
