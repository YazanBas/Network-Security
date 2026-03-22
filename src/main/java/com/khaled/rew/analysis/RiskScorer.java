package com.khaled.rew.analysis;

import java.util.List;

/*
  Converts rule hits into a final alert level.
 */
public class RiskScorer {

    public AlertLevel score(List<RuleHit> hits) {
        if (hits.isEmpty()) return AlertLevel.SAFE;

        int maxSeverity = hits.stream()
                .mapToInt(RuleHit::getSeverity)
                .max()
                .orElse(1);

        if (maxSeverity >= 3) return AlertLevel.CRITICAL;
        return AlertLevel.SUSPICIOUS;
    }
}
