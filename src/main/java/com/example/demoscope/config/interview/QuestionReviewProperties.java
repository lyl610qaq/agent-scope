package com.example.demoscope.config.interview;

import java.time.Duration;
import java.util.List;
import com.google.re2j.Pattern;
import com.google.re2j.PatternSyntaxException;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("agentscope.interview.question-review")
public class QuestionReviewProperties {
    private int maxAttempts = 3;
    private Duration totalTimeout = Duration.ofSeconds(120);
    private int minLength = 8;
    private int maxLength = 2000;
    private int semanticTopK = 5;
    private String ruleVersion = "question-review-v1";
    private List<String> allowedDomains = List.of("JAVA", "CONCURRENCY", "JVM", "SPRING",
            "DATABASE", "CACHE", "MESSAGING", "NETWORK", "SYSTEM_DESIGN", "TROUBLESHOOTING");
    private List<String> allowedTags = List.of("JAVA", "CONCURRENCY", "JVM", "SPRING", "DATABASE",
            "CACHE", "MESSAGING", "NETWORK", "SYSTEM_DESIGN", "TROUBLESHOOTING", "SQL",
            "REDIS", "MYSQL", "POSTGRESQL", "COLLECTIONS", "ENGINEERING");
    private List<String> blockedPatterns = List.of(
            "\\{\\{[^{}\\r\\n]{1,256}\\}\\}|\\$\\{[^{}\\r\\n]{1,256}\\}",
            "(?im)^[ \\t]{0,16}(?:answer|solution|\u53c2\u8003\u7b54\u6848|"
                    + "\u6807\u51c6\u7b54\u6848|\u7b54\u6848)[ \\t]{0,16}[:\uFF1A]");
    private List<String> technicalExamples = List.of();
    private List<String> nonTechnicalExamples = List.of();

    public void validate() {
        between(maxAttempts, 1, 10, "max-attempts");
        if (totalTimeout == null || totalTimeout.compareTo(Duration.ofMillis(1)) < 0
                || totalTimeout.compareTo(Duration.ofMinutes(10)) > 0) {
            throw new IllegalArgumentException("total-timeout must be between 1ms and 10m");
        }
        between(minLength, 1, 8192, "min-length");
        between(maxLength, minLength, 8192, "max-length");
        between(semanticTopK, 1, 30, "semantic-top-k");
        requireText(ruleVersion, 80, "rule-version");
        requireTexts(allowedDomains, 1, 64, 80, "allowed-domains");
        requireTexts(allowedTags, 1, 128, 80, "allowed-tags");
        requireTexts(blockedPatterns, 0, 32, 512, "blocked-patterns");
        requireTexts(technicalExamples, 0, 20, maxLength, "technical-examples");
        requireTexts(nonTechnicalExamples, 0, 20, maxLength, "non-technical-examples");
        compiledPatterns();
    }

    public List<Pattern> compiledPatterns() {
        requireTexts(blockedPatterns, 0, 32, 512, "blocked-patterns");
        return blockedPatterns.stream().map(QuestionReviewProperties::compileRestricted).toList();
    }

    // RE2/J provides non-backtracking matching; this additional policy restricts rule syntax.
    private static Pattern compileRestricted(String expression) {
        Pattern pattern;
        try {
            pattern = Pattern.compile(expression);
        } catch (PatternSyntaxException exception) {
            throw new IllegalArgumentException("blocked-patterns contains unsupported RE2 syntax", exception);
        }
        boolean inClass = false;
        for (int i = 0; i < expression.length(); i++) {
            char c = expression.charAt(i);
            if (c == '\\') {
                char escaped = expression.charAt(++i);
                if (Character.isDigit(escaped) || escaped == 'k'
                        || escaped == 'Q' || escaped == 'E') {
                    throw new IllegalArgumentException("blocked-patterns cannot use references or quoting");
                }
                if ((escaped == 'p' || escaped == 'P' || escaped == 'x')
                        && i + 1 < expression.length() && expression.charAt(i + 1) == '{') {
                    i = expression.indexOf('}', i + 2);
                }
                continue;
            }
            if (c == '[') {
                if (inClass) {
                    throw new IllegalArgumentException("blocked-patterns cannot use nested character classes");
                }
                inClass = true;
            } else if (c == ']' && inClass) {
                inClass = false;
            } else if (!inClass) {
                if (c == '*' || c == '+') {
                    throw new IllegalArgumentException("blocked-patterns must use bounded repetition");
                }
                if (c == '(' && i + 1 < expression.length() && expression.charAt(i + 1) == '?') {
                    if (expression.startsWith("(?:", i)) {
                        i += 2;
                    } else {
                        int end = expression.indexOf(')', i + 2);
                        if (end < 0 || !expression.substring(i + 2, end).matches("[idmsuxU-]{1,16}")) {
                            throw new IllegalArgumentException("blocked-patterns cannot use lookarounds");
                        }
                        i = end;
                    }
                } else if (c == '?') {
                    throw new IllegalArgumentException("blocked-patterns cannot quantify groups or use optional repeats");
                } else if (c == '{') {
                    int end = expression.indexOf('}', i + 1);
                    String range = end < 0 ? "" : expression.substring(i + 1, end);
                    if (i == 0 || expression.charAt(i - 1) == ')'
                            || !range.matches("[0-9]{1,3}(,[0-9]{1,3})?")) {
                        throw new IllegalArgumentException("blocked-patterns must repeat atoms with a bounded range");
                    }
                    String[] bounds = range.split(",");
                    int lower = Integer.parseInt(bounds[0]);
                    int upper = Integer.parseInt(bounds[bounds.length - 1]);
                    if (lower > upper || upper > 256) {
                        throw new IllegalArgumentException("blocked-patterns repetition must not exceed 256");
                    }
                    i = end;
                }
            }
        }
        return pattern;
    }

    private static void between(int value, int lower, int upper, String name) {
        if (value < lower || value > upper) {
            throw new IllegalArgumentException(name + " is outside its permitted range");
        }
    }

    private static void requireText(String text, int max, String name) {
        if (text == null || text.isBlank() || text.codePointCount(0, text.length()) > max) {
            throw new IllegalArgumentException(name + " must contain bounded non-blank text");
        }
    }

    private static void requireTexts(List<String> texts, int min, int max, int length, String name) {
        if (texts == null || texts.size() < min || texts.size() > max) {
            throw new IllegalArgumentException(name + " has an invalid item count");
        }
        texts.forEach(text -> requireText(text, length, name));
    }

    private static List<String> copy(List<String> values) {
        return values == null ? null : List.copyOf(values);
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public Duration getTotalTimeout() {
        return totalTimeout;
    }

    public void setTotalTimeout(Duration totalTimeout) {
        this.totalTimeout = totalTimeout;
    }

    public int getMinLength() {
        return minLength;
    }

    public void setMinLength(int minLength) {
        this.minLength = minLength;
    }

    public int getMaxLength() {
        return maxLength;
    }

    public void setMaxLength(int maxLength) {
        this.maxLength = maxLength;
    }

    public int getSemanticTopK() {
        return semanticTopK;
    }

    public void setSemanticTopK(int semanticTopK) {
        this.semanticTopK = semanticTopK;
    }

    public String getRuleVersion() {
        return ruleVersion;
    }

    public void setRuleVersion(String ruleVersion) {
        this.ruleVersion = ruleVersion;
    }

    public List<String> getAllowedDomains() {
        return allowedDomains;
    }

    public void setAllowedDomains(List<String> allowedDomains) {
        this.allowedDomains = copy(allowedDomains);
    }

    public List<String> getAllowedTags() {
        return allowedTags;
    }

    public void setAllowedTags(List<String> allowedTags) {
        this.allowedTags = copy(allowedTags);
    }

    public List<String> getBlockedPatterns() {
        return blockedPatterns;
    }

    public void setBlockedPatterns(List<String> blockedPatterns) {
        this.blockedPatterns = copy(blockedPatterns);
    }

    public List<String> getTechnicalExamples() {
        return technicalExamples;
    }

    public void setTechnicalExamples(List<String> technicalExamples) {
        this.technicalExamples = copy(technicalExamples);
    }

    public List<String> getNonTechnicalExamples() {
        return nonTechnicalExamples;
    }

    public void setNonTechnicalExamples(List<String> nonTechnicalExamples) {
        this.nonTechnicalExamples = copy(nonTechnicalExamples);
    }
}
