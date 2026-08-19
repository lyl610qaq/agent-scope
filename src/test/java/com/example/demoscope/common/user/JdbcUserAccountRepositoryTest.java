package com.example.demoscope.common.user;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.demoscope.constant.user.UserAuthErrorCode;
import com.example.demoscope.domain.user.UserAccount;
import com.example.demoscope.domain.user.UserAuthException;
import com.example.demoscope.domain.user.UserStatus;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.RowMapper;

class JdbcUserAccountRepositoryTest {

    private JdbcOperations jdbc;
    private JdbcUserAccountRepository repository;

    @BeforeEach
    void setUp() {
        jdbc = mock(JdbcOperations.class);
        repository = new JdbcUserAccountRepository(jdbc);
    }

    @Test
    void phoneAccountLookupOnlyMatchesPhoneColumn() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of(user()));

        Optional<UserAccount> result = repository.findByAccount("13800138000");

        assertEquals(user(), result.orElseThrow());
        verify(jdbc).query(
                contains("where phone = ?"),
                any(RowMapper.class),
                eq("13800138000"));
    }

    @Test
    void usernameAccountLookupOnlyMatchesUsernameColumn() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of(user()));

        Optional<UserAccount> result = repository.findByAccount("zhangsan");

        assertEquals(user(), result.orElseThrow());
        verify(jdbc).query(
                contains("where username = ?"),
                any(RowMapper.class),
                eq("zhangsan"));
    }

    @Test
    void insertUsesDatabaseConflictAsFinalGuard() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenReturn(List.of());

        assertEquals(Optional.empty(), repository.insert(user()));

        verify(jdbc).query(
                contains("on conflict do nothing"),
                any(RowMapper.class),
                any(Object[].class));
    }

    @Test
    void checksUsernameAndPhoneIndependently() {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), any(Object[].class)))
                .thenReturn(Boolean.TRUE);

        assertTrue(repository.existsByUsername("zhangsan"));
        assertTrue(repository.existsByPhone("13800138000"));

        verify(jdbc).queryForObject(
                contains("where username = ?"),
                eq(Boolean.class),
                eq("zhangsan"));
        verify(jdbc).queryForObject(
                contains("where phone = ?"),
                eq(Boolean.class),
                eq("13800138000"));
    }

    @Test
    void hidesDatabaseFailureBehindStableServiceError() {
        when(jdbc.query(anyString(), any(RowMapper.class), any(Object[].class)))
                .thenThrow(new DataAccessResourceFailureException("secret jdbc url"));

        UserAuthException exception = assertThrows(
                UserAuthException.class,
                () -> repository.findByAccount("zhangsan"));

        assertEquals(UserAuthErrorCode.USER_SERVICE_UNAVAILABLE, exception.code());
        assertEquals("user service unavailable", exception.getMessage());
    }

    @Test
    void schemaDefinesNamedUniqueConstraints() throws Exception {
        String sql = Files.readString(Path.of("src/main/resources/user-schema.sql"));

        assertTrue(sql.contains("create table if not exists app_user"));
        assertTrue(sql.contains("constraint app_user_username_uk unique"));
        assertTrue(sql.contains("constraint app_user_phone_uk unique"));
        assertTrue(sql.contains("'ACTIVE', 'DISABLED'"));
    }

    private UserAccount user() {
        return new UserAccount(
                UUID.fromString("56ac759b-b965-432f-852a-1cf21557c00c"),
                "zhangsan",
                "13800138000",
                "{bcrypt}hash",
                "张三",
                UserStatus.ACTIVE,
                Instant.parse("2026-08-19T01:00:00Z"),
                Instant.parse("2026-08-19T01:00:00Z"));
    }
}
