package com.example.demoscope.service.user;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.demoscope.biz.user.UserLoginBiz;
import com.example.demoscope.biz.user.UserLogoutBiz;
import com.example.demoscope.biz.user.UserRegistrationBiz;
import com.example.demoscope.domain.user.LoginResult;
import com.example.demoscope.domain.user.UserAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

class UserAuthServiceTest {

    private UserRegistrationBiz registration;
    private UserLoginBiz login;
    private UserLogoutBiz logout;
    private TransactionOperations transactions;
    private UserAuthService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        registration = mock(UserRegistrationBiz.class);
        login = mock(UserLoginBiz.class);
        logout = mock(UserLogoutBiz.class);
        transactions = mock(TransactionOperations.class);
        when(transactions.execute(any(TransactionCallback.class)))
                .thenAnswer(invocation -> invocation
                        .<TransactionCallback<Object>>getArgument(0)
                        .doInTransaction(mock(TransactionStatus.class)));
        service = new UserAuthService(registration, login, logout, transactions);
    }

    @Test
    void registrationRunsInsidePostgresTransaction() {
        UserAccount expected = mock(UserAccount.class);
        when(registration.register("user", "13800138000", "secret123", "昵称"))
                .thenReturn(expected);

        UserAccount result = service.register(
                "user", "13800138000", "secret123", "昵称");

        assertSame(expected, result);
        verify(transactions).execute(any(TransactionCallback.class));
    }

    @Test
    void loginAndLogoutAreDirectlyDelegated() {
        LoginResult expected = mock(LoginResult.class);
        when(login.login("user", "secret123", "127.0.0.1"))
                .thenReturn(expected);

        assertSame(expected, service.login("user", "secret123", "127.0.0.1"));
        service.logout("raw-token");

        verify(logout).logout("raw-token");
    }
}
