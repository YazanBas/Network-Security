package com.khaled.rew.analysis;

// Represents a rule that was triggered
 
public class RuleHit {
    private final String ruleName;
    private final String message;
    private final int severity; // 1=low, 2=medium, 3=high

    public RuleHit(String ruleName, String message, int severity) {
        this.ruleName = ruleName;
        this.message = message;
        this.severity = severity;
    }

    public String getRuleName() {
        return ruleName;
    }

    public String getMessage() {
        return message;
    }

    public int getSeverity() {
        return severity;
    }
}
