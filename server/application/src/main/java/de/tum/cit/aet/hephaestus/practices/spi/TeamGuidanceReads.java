package de.tum.cit.aet.hephaestus.practices.spi;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A project team's lasting guidance as one reader may read it (ADR 0160, ADR 0167). The text comes only with
 * {@link State#READABLE}: a current member, or the workspace's staff (an active owner or admin), reads every revision
 * whose reviews they may read and whose evidence still stands, also one written before a member joined. Anyone else
 * finds nothing.
 *
 * <p>The read checks the account's status through the content audience guard. It does not check the practice's
 * feedback setting: the caller checks that before it shows the text.
 */
public interface TeamGuidanceReads {

    /** The latest revision of the team's guidance on the practice, as the reader may read it; empty for anyone else. */
    Optional<TeamGuidance> current(long workspaceId, UUID teamId, long practiceId, long readerAccountId);

    /** One revision of the team's guidance, as the reader may read it; {@link State#MISSING} for anyone else. */
    TeamGuidance revision(long workspaceId, UUID teamId, UUID revisionId, long readerAccountId);

    /**
     * The team's current guidance that every current member may read, whenever they joined: the latest revision of each
     * entry that is not retired or stale. A source review with neither a seal nor a close keeps its revision out.
     */
    List<TeamGuidanceSince> currentForTeam(long workspaceId, UUID teamId);

    /** One revision for the whole team, with its write time and the earliest seal of the reviews it rests on. */
    record TeamGuidanceSince(
            UUID adviceId, UUID revisionId, long practiceId, String text, Instant writtenAt, Instant earliestSeal) {}

    /** A revision as one reader may see it; {@code text} is set only when {@code state} is {@link State#READABLE}. */
    record TeamGuidance(
            @Nullable UUID adviceId,
            @Nullable UUID revisionId,
            int number,
            State state,
            @Nullable String text,
            @Nullable Instant writtenAt) {

        /** For a reader who may not read the team, or a revision of no guidance of this team and workspace. */
        public static TeamGuidance missing() {
            return new TeamGuidance(null, null, 0, State.MISSING, null, null);
        }
    }

    enum State {
        /** The reader may read it, and its text comes with it. */
        READABLE,
        /** It rests on a review the reader may not read. */
        UNAVAILABLE,
        /** Its evidence ended or went, so it no longer holds text a member may read. */
        STALE,
        /** A later revision of the same guidance replaced it. */
        SUPERSEDED,
        /** The team's guidance on the practice was retired. */
        RETIRED,
        /** No such guidance for this team and workspace, or the reader is not a member. */
        MISSING
    }
}
