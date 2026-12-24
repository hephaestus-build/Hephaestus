package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedExtent;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Draft;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Preview;
import de.tum.cit.aet.hephaestus.work.spi.TeamSubmissions.Submitted;
import java.time.Instant;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Takes the work that a member captures in a tool for a private review, and reads it back for that member alone (ADR
 * 0165). The module that stores submitted work implements it.
 *
 * <p>Each method except {@link #delete} checks that the workspace is active and that the account behind the act is
 * active and a current member. A {@link TeamSubmissionRefusedException} answers each of these causes with one reason,
 * so it does not say which one it is. {@link #preview} and {@link #submit} also refuse where the workspace takes no
 * private review, where the member's own AI choice allows none, and where the member holds too much captured content.
 * Each of those has a reason of its own, which says what to change. The item id of an answer is the captured work's own
 * id.
 */
public interface MemberCaptures {
    /** Reads the work as {@link #submit} would and stores nothing. */
    Preview preview(PersonAct act, long workspaceId, Draft draft, CapturedExtent extent);

    /**
     * Stores the work as a new immutable version of the work that the draft's source key names. It returns an existing
     * version where the request key already made one from the same draft, or where the newest version still holds the
     * same document with the same extent.
     *
     * @param draft a draft with a source key, and without an item, a note or a live link
     * @param extent how much of the work the draft holds, which only its sender knows
     */
    Submitted submit(PersonAct act, long workspaceId, Draft draft, CapturedExtent extent, UUID requestKey);

    /**
     * The member's work with this source key while it has an available version. An unknown key and the key of another
     * member's work both answer empty.
     */
    Optional<Long> workWithSource(PersonAct act, long workspaceId, UUID sourceKey);

    /** The member's captured version while it is available. An unknown one and another member's both answer empty. */
    Optional<Captured> version(PersonAct act, long workspaceId, UUID versionId);

    /**
     * What the captured version calls each of {@code elementIds}, for a page that names what an observation cites. An
     * element that the version does not hold is absent, and so is each element of a version that is not available.
     */
    Map<String, String> labels(PersonAct act, long workspaceId, UUID versionId, Collection<String> elementIds);

    /**
     * Deletes every version of the member's work with this source key, in each workspace that holds one, also where the
     * member is a member no more. An unknown key and the key of another member's work change nothing and are no error.
     * The results that rest on the versions are unreadable at once, and the job for ended versions deletes them.
     */
    void delete(PersonAct act, UUID sourceKey);

    /** @param capturedAt when the member sent the work, which a page names instead of a version of the source */
    record Captured(long workId, UUID versionId, @Nullable String title, Instant capturedAt, Instant expiresAt) {}
}
