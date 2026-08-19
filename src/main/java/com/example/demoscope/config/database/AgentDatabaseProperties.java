package com.example.demoscope.config.database;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("agentscope.database")
public class AgentDatabaseProperties {

    private String url;
    private String username = "";
    private String password = "";

    public String getUrl() {
        if (url == null || url.isBlank()) {
            throw new IllegalArgumentException(
                    "agentscope.database.url must not be blank");
        }
        return url.trim();
    }

    public void setUrl(String url) {
        this.url = url;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username == null ? "" : username.trim();
    }

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password == null ? "" : password;
    }
}
