package com.example.demoscope.domain.user;

import java.util.Optional;

public interface UserAccountRepository {

    Optional<UserAccount> findByAccount(String normalizedAccount);

    boolean existsByUsername(String username);

    boolean existsByPhone(String phone);

    Optional<UserAccount> insert(UserAccount user);
}
