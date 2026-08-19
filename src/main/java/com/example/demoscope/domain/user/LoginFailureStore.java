package com.example.demoscope.domain.user;

import java.time.Duration;

public interface LoginFailureStore {

    int increment(String key, Duration window);

    void decrement(String key);

    void clear(String key);
}
