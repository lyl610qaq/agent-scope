package com.example.demoscope.biz.interview;

import jakarta.servlet.http.HttpServletRequest;

public interface InterviewUserProvider {

    String requireUserId(HttpServletRequest request);

    String requireUserId(String rawToken, String anonymousSessionId);
}
