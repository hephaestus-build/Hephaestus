package de.tum.cit.aet.hephaestus.reviews.step;

public record ReviewCallLimits(int agentsAtOnce, int calls, int modelCallsOfAgent, int answerBytes) {
    public static final ReviewCallLimits STANDARD = new ReviewCallLimits(4, 1_000, 40, 128 * 1024);
}
