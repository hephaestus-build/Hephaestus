package de.tum.cit.aet.hephaestus.context.commands.action;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/**
 * The GitHub issues of product-feedback reports, as their {@link #KIND} actions know them. One action
 * owns one issue from its first write to its removal, so its row stays until the issue needs nothing more.
 *
 * <p>The second part of a lane, {@code file_issue:<report>} or {@code file_issue:<report>:<marker>}, is the report. It
 * finds the actions of a report that an erasure already deleted. A place is the adapter's own text; the outbox only
 * keeps it. {@link IssueRemovals} has what an erasure asks of them.
 */
public interface IssueActions {
    /**
     * One GitHub issue of a product-feedback report, for the instance, from its first write to its removal: file it,
     * publish it as a new public issue, move it to the private repository, or scrub it ({@link Wanted#GONE}). Its marker
     * or its number finds it, so an attempt whose write may have started looks before it writes. The removal has no
     * report left to take the restore time from, and each of its steps can repeat.
     */
    ActionKind KIND = ActionKind.readBack("FILE_ISSUE", "task", RestoreScopeRule.SOURCE_TIME)
            .forInstance()
            .wantedAgain()
            .removalRepeats();

    /**
     * @param mayExist a write may have made the issue, a restore check found it and no later read missed it, or a
     *     check still has to look for it. False proves nothing after a restore: before the barrier marks an action, and
     *     after an admin stopped its check, the issue can exist. The caller then has to look for it where the report was
     *     filed
     * @param place where the issue is or can be, once a write may have started
     */
    record IssueAction(
            UUID id,
            UUID report,
            String key,
            Wanted wanted,
            ActionState state,
            boolean mayExist,
            @Nullable ActionStopReason reason,
            @Nullable String place,
            Instant createdAt,
            @Nullable Instant endedAt) {}

    /** The report of an action, which never changes. Empty when the action is gone. */
    Optional<UUID> reportOf(UUID actionId);

    /** The actions of these reports, oldest first. */
    List<IssueAction> of(Collection<UUID> reports);

    /**
     * Locks the actions of these reports and those that name this account, in the order of their ids. It comes after
     * the caller's locks of the filings and needs the caller's transaction. Who adds an action of a report holds the lock
     * of its filing, so the answer has every action of these reports.
     */
    List<IssueAction> lock(Collection<UUID> reports, @Nullable Long accountId);

    /**
     * Keeps where the issue is while the attempt still holds its action, so that a later attempt, a removal and an
     * erasure know it. It belongs into the check of {@link ActionAttempt.Fence#beginWrite}, so that an action whose
     * write may have made an issue has a place.
     *
     * @param place null when a complete search showed that nothing is at the place that an earlier attempt kept
     * @return false when the attempt no longer holds the action
     */
    boolean keepPlace(ActionAttempt attempt, @Nullable String place);

    /** Keeps where a restore check found the issue. It belongs into {@link RestoreFollowUp#apply}. */
    void keepPlace(ActionCheck check, String place);

    /**
     * Gives an action that has not ended another wish for its issue, which replaces the wish before. The action keeps
     * its lane and its place. The new wish starts after a write that may still run has ended, and an attempt that still
     * runs can no longer write or end the action. When that attempt may have written, the next one looks first.
     *
     * @return false when the action ended, waits for its restore check, or removes its issue
     */
    boolean replace(IssueAction action, JsonNode payload);

    /** Deletes actions that own no issue: one whose issue cannot exist, or a search that has its answer. */
    void forget(Collection<UUID> ids);
}
