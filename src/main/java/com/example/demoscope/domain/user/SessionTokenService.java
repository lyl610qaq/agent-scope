package com.example.demoscope.domain.user;

public interface SessionTokenService {

    SessionToken generate();

    String digest(String rawToken);
}
