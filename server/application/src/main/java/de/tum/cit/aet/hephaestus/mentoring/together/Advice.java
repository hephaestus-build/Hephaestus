package de.tum.cit.aet.hephaestus.mentoring.together;

import org.jspecify.annotations.Nullable;

/** What a person's Mentor adds to the plan after a review. */
public record Advice(
        long person,
        Kind kind,
        @Nullable String text,
        @Nullable String until,
        long n) {
    public enum Kind {
        NOTHING,
        CONSIDER,
        WAIT,
    }
}
