package de.tum.cit.aet.hephaestus.work.spi;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Objects;

public record ItemKind(String value) {
    public static final int MAX_LENGTH = 64;

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    public ItemKind {
        Objects.requireNonNull(value);
        if (value.length() > MAX_LENGTH || !value.matches("[a-z][a-z0-9_]*[.][a-z][a-z0-9_]*"))
            throw new IllegalArgumentException("Invalid item kind");
    }

    @JsonValue
    @Override
    public String value() {
        return value;
    }

    /** The prefix of every kind of work that a team project owns and submits (ADR 0165). */
    public static final String TEAM_WORK_PREFIX = "team.";

    /** Whether the kind is work that a team project owns and submits (ADR 0165). */
    public boolean isTeamWork() {
        return value.startsWith(TEAM_WORK_PREFIX);
    }

    /** Whether a repository on a Git provider holds work of the kind. */
    public boolean isRepositoryWork() {
        return value.startsWith("scm.");
    }

    /** A board that one member captured for a private review. It belongs to that person, and no team has it. */
    public static final String CAPTURED_BOARD = "design.board";

    /** Whether the kind is work that one member captured for a private review: only that member reads it. */
    public boolean isCapturedWork() {
        return value.equals(CAPTURED_BOARD);
    }

    /**
     * Whether a review reads the kind only as a version that a person sent to Hephaestus and that never changes: the
     * work of a team project, and the work that one member captured. Ask {@link #isTeamWork} where a team is meant.
     */
    public boolean isSubmittedWork() {
        return isTeamWork() || isCapturedWork();
    }
}
