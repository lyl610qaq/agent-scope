package com.example.demoscope.biz.user;

import com.example.demoscope.constant.user.UserAuthErrorCode;
import com.example.demoscope.domain.user.PasswordHasher;
import com.example.demoscope.domain.user.UserAccount;
import com.example.demoscope.domain.user.UserAccountRepository;
import com.example.demoscope.domain.user.UserAuthException;
import com.example.demoscope.domain.user.UserSecurityEventRecorder;
import com.example.demoscope.domain.user.UserStatus;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;

public final class UserRegistrationBiz {

    private final UserInputNormalizer normalizer;
    private final UserAccountRepository repository;
    private final PasswordHasher passwordHasher;
    private final UserSecurityEventRecorder recorder;
    private final Supplier<UUID> idSupplier;
    private final Clock clock;

    public UserRegistrationBiz(
            UserInputNormalizer normalizer,
            UserAccountRepository repository,
            PasswordHasher passwordHasher,
            UserSecurityEventRecorder recorder,
            Supplier<UUID> idSupplier,
            Clock clock) {
        this.normalizer = Objects.requireNonNull(normalizer, "normalizer");
        this.repository = Objects.requireNonNull(repository, "repository");
        this.passwordHasher = Objects.requireNonNull(passwordHasher, "passwordHasher");
        this.recorder = Objects.requireNonNull(recorder, "recorder");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public UserAccount register(
            String username,
            String phone,
            String password,
            String nickname) {
        try {
            String normalizedUsername = normalizer.username(username);
            String normalizedPhone = normalizer.phone(phone);
            String normalizedPassword = normalizer.password(password);
            String normalizedNickname = normalizer.nickname(nickname);
            rejectExisting(normalizedUsername, normalizedPhone);

            Instant now = clock.instant();
            UserAccount candidate = new UserAccount(
                    idSupplier.get(),
                    normalizedUsername,
                    normalizedPhone,
                    passwordHasher.hash(normalizedPassword),
                    normalizedNickname,
                    UserStatus.ACTIVE,
                    now,
                    now);
            Optional<UserAccount> inserted = repository.insert(candidate);
            UserAccount user = inserted.orElseGet(() -> {
                rejectExisting(normalizedUsername, normalizedPhone);
                throw new UserAuthException(
                        UserAuthErrorCode.USER_SERVICE_UNAVAILABLE,
                        "user service unavailable");
            });
            recorder.record(
                    "REGISTER", "SUCCESS", user.id().toString(), null);
            return user;
        } catch (UserAuthException exception) {
            recorder.record("REGISTER", "FAILED", null, exception.code());
            throw exception;
        }
    }

    private void rejectExisting(String username, String phone) {
        if (repository.existsByUsername(username)) {
            throw new UserAuthException(
                    UserAuthErrorCode.USER_USERNAME_CONFLICT,
                    "username already exists");
        }
        if (repository.existsByPhone(phone)) {
            throw new UserAuthException(
                    UserAuthErrorCode.USER_PHONE_CONFLICT,
                    "phone already exists");
        }
    }
}
