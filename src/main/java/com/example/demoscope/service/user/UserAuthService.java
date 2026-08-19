package com.example.demoscope.service.user;

import com.example.demoscope.biz.user.UserLoginBiz;
import com.example.demoscope.biz.user.UserLogoutBiz;
import com.example.demoscope.biz.user.UserRegistrationBiz;
import com.example.demoscope.domain.user.LoginResult;
import com.example.demoscope.domain.user.UserAccount;
import java.util.Objects;
import org.springframework.transaction.support.TransactionOperations;

public final class UserAuthService {

    private final UserRegistrationBiz registration;
    private final UserLoginBiz login;
    private final UserLogoutBiz logout;
    private final TransactionOperations transactions;

    public UserAuthService(
            UserRegistrationBiz registration,
            UserLoginBiz login,
            UserLogoutBiz logout,
            TransactionOperations transactions) {
        this.registration = Objects.requireNonNull(registration, "registration");
        this.login = Objects.requireNonNull(login, "login");
        this.logout = Objects.requireNonNull(logout, "logout");
        this.transactions = Objects.requireNonNull(transactions, "transactions");
    }

    public UserAccount register(
            String username,
            String phone,
            String password,
            String nickname) {
        return Objects.requireNonNull(transactions.execute(status ->
                registration.register(username, phone, password, nickname)));
    }

    public LoginResult login(
            String account,
            String password,
            String sourceIp) {
        return login.login(account, password, sourceIp);
    }

    public void logout(String rawToken) {
        logout.logout(rawToken);
    }
}
