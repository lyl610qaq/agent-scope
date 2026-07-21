package com.example.demoscope.biz.auth;

import jakarta.servlet.http.HttpServletRequest;

public interface CurrentUserProvider {

    String requireUserId(HttpServletRequest request);

    String requireUserId(String rawToken);
}
