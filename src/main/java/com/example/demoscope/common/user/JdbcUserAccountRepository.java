package com.example.demoscope.common.user;

import com.example.demoscope.constant.user.UserAuthErrorCode;
import com.example.demoscope.domain.user.UserAccount;
import com.example.demoscope.domain.user.UserAccountRepository;
import com.example.demoscope.domain.user.UserAuthException;
import com.example.demoscope.domain.user.UserStatus;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.RowMapper;

public final class JdbcUserAccountRepository
        implements UserAccountRepository {

    private static final String SELECT_COLUMNS = """
            id, username, phone, password_hash, nickname,
            status, created_at, updated_at
            """;
    private static final Pattern PHONE = Pattern.compile("^1[3-9]\\d{9}$");

    private static final RowMapper<UserAccount> ROW_MAPPER = (rs, rowNum) ->
            new UserAccount(
                    rs.getObject("id", UUID.class),
                    rs.getString("username"),
                    rs.getString("phone"),
                    rs.getString("password_hash"),
                    rs.getString("nickname"),
                    UserStatus.valueOf(rs.getString("status")),
                    rs.getTimestamp("created_at").toInstant(),
                    rs.getTimestamp("updated_at").toInstant());

    private final JdbcOperations jdbc;

    public JdbcUserAccountRepository(JdbcOperations jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<UserAccount> findByAccount(String normalizedAccount) {
        try {
            String accountColumn = PHONE.matcher(normalizedAccount).matches()
                    ? "phone"
                    : "username";
            List<UserAccount> users = jdbc.query(
                    "select " + SELECT_COLUMNS
                            + " from app_user"
                            + " where " + accountColumn + " = ?",
                    ROW_MAPPER,
                    normalizedAccount);
            return users.stream().findFirst();
        } catch (DataAccessException exception) {
            throw unavailable(exception);
        }
    }

    @Override
    public boolean existsByUsername(String username) {
        return exists("username", username);
    }

    @Override
    public boolean existsByPhone(String phone) {
        return exists("phone", phone);
    }

    @Override
    public Optional<UserAccount> insert(UserAccount user) {
        try {
            List<UserAccount> inserted = jdbc.query(
                    "insert into app_user ("
                            + "id, username, phone, password_hash, nickname, "
                            + "status, created_at, updated_at) "
                            + "values (?, ?, ?, ?, ?, ?, ?, ?) "
                            + "on conflict do nothing returning "
                            + SELECT_COLUMNS,
                    ROW_MAPPER,
                    user.id(),
                    user.username(),
                    user.phone(),
                    user.passwordHash(),
                    user.nickname(),
                    user.status().name(),
                    Timestamp.from(user.createdAt()),
                    Timestamp.from(user.updatedAt()));
            return inserted.stream().findFirst();
        } catch (DataAccessException exception) {
            throw unavailable(exception);
        }
    }

    private boolean exists(String column, String value) {
        try {
            Boolean exists = jdbc.queryForObject(
                    "select exists(select 1 from app_user where "
                            + column
                            + " = ?)",
                    Boolean.class,
                    value);
            return Boolean.TRUE.equals(exists);
        } catch (DataAccessException exception) {
            throw unavailable(exception);
        }
    }

    private UserAuthException unavailable(DataAccessException cause) {
        return new UserAuthException(
                UserAuthErrorCode.USER_SERVICE_UNAVAILABLE,
                "user service unavailable",
                cause);
    }
}
