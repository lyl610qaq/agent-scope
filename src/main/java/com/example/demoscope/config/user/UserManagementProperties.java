package com.example.demoscope.config.user;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("agentscope.user")
public class UserManagementProperties {

    private boolean enabled = true;

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }
}
