package com.sadak.desktop.live;

import com.sadak.desktop.model.RiskBand;

import java.util.List;
import java.util.stream.Collectors;

/** What the rules found for one trip: a light, points and a readable reason for each rule that holds. */
public record RiskAssessment(int score, RiskBand band, List<Contribution> contributions,
                             int worstLateMinutes, int shipmentsAtRisk, int shipmentsLate) {

    /** One rule that holds; {@code watch} rules are heads-ups, the others need action. */
    public record Contribution(String code, String label, int points, String detail, boolean watch) {
    }

    public boolean has(String code) {
        return contributions.stream().anyMatch(c -> c.code().equals(code));
    }

    public Contribution get(String code) {
        return contributions.stream().filter(c -> c.code().equals(code)).findFirst().orElse(null);
    }

    public String explanation() {
        if (contributions.isEmpty()) {
            return "Nothing wrong";
        }
        return contributions.stream().map(c -> "+" + c.points() + " " + c.label() + " — " + c.detail())
            .collect(Collectors.joining("\n"));
    }
}
