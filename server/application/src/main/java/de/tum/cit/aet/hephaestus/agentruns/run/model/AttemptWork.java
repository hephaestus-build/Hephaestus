package de.tum.cit.aet.hephaestus.agentruns.run.model;

/** The model calls that an attempt made, and the tokens that they reported. */
public record AttemptWork(long calls, long inputTokens, long outputTokens, long modelCallsOfAgent) {
    public AttemptWork(long calls, long inputTokens, long outputTokens) {
        this(calls, inputTokens, outputTokens, Long.MAX_VALUE);
    }
}
