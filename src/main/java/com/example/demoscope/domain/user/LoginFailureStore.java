package com.example.demoscope.domain.user;

import java.time.Duration;

public interface LoginFailureStore {

    int failures(String key);

    int increment(String key, Duration window);

    void clear(String key);
}
