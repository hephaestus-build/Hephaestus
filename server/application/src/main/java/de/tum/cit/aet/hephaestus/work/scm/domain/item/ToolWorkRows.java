package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadPipelineDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.ReviewDecision;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * What the stored rows of one tool say of its work, by the tool's own source ids.
 *
 * <p>The caller has proven in the same REPEATABLE_READ transaction that the reader may open this work: its item is live, a
 * connection reads its repository now, and the reader has the right to this kind of work there. So an implementation asks
 * nothing about workspaces or readers, and it must not be called with an id from a request.
 *
 * <p>It leaves out what nobody may see: deleted, confidential and erased work, an erased person, a review that was not
 * submitted. A fact that the tool does not have or that was never read is null, never 0 and never an empty name. A list of
 * what the tool does not have is empty.
 */
public interface ToolWorkRows {
    IntegrationKind tool();

    /** The head of the page of an issue or a pull request. */
    Optional<Work> work(ItemKind kind, long sourceId);

    /** The author, the assignees, and who closed or merged the work as it stands now. */
    List<Involved> people(ItemKind kind, long sourceId);

    Map<Long, List<Label>> labels(ItemKind kind, Collection<Long> sourceIds);

    /**
     * Everybody who reviews a pull request or is asked to, once each, and where their review stands by the rule of the
     * tool. Without the author and without automated accounts.
     */
    Map<Long, List<Reviewer>> reviewers(Collection<Long> sourceIds);

    /** The teams that are asked to review, of these organizations. The caller leaves out a team that is hidden. */
    List<TeamRequest> requestedTeams(long sourceId, Collection<Long> organizations);

    /** Of these commits only the stored ones. An erased author gives {@code erased} and no account. */
    List<CommitAuthor> commitAuthors(long sourceId, Collection<String> shas);

    /**
     * What happened, latest first, as the rows say it now. It is not a complete history: of a state that came back, such as
     * a second close, a tool can keep only the last one.
     */
    List<Event> history(ItemKind kind, long sourceId, int maximum);

    /** The comments on lines of a pull request, latest first. */
    List<Reply> replies(long sourceId, int maximum);

    record Account(
            long id,
            String login,
            @Nullable String name,
            @Nullable String avatar,
            @Nullable String url) {}

    /**
     * @param state OPEN, CLOSED or MERGED
     * @param decision what the tool says about all reviews together
     * @param checked the commit that {@code checks} belong to. They say nothing about another head
     * @param mergeable GitHub's word; null for a tool without it
     * @param mergeStatus the tool's own word for why the work can or cannot be merged now
     * @param milestoneState OPEN or CLOSED
     */
    record Work(
            long repositoryId,
            long providerId,
            String path,
            @Nullable String url,
            String state,
            @Nullable String body,
            @Nullable Instant createdAt,
            @Nullable Instant updatedAt,
            @Nullable Boolean draft,
            @Nullable ReviewDecision decision,
            @Nullable String head,
            @Nullable String base,
            @Nullable String sha,
            @Nullable String baseSha,
            @Nullable String checked,
            @Nullable CheckState checks,
            @Nullable HeadCheckRuns runs,
            @Nullable HeadPipelineDetails pipeline,
            @Nullable Instant checksAt,
            @Nullable Integer changedFiles,
            @Nullable Integer additions,
            @Nullable Integer deletions,
            @Nullable Integer commits,
            @Nullable Instant closedAt,
            @Nullable Instant mergedAt,
            @Nullable String mergeCommitSha,
            @Nullable Boolean mergeable,
            @Nullable String mergeStatus,
            @Nullable String milestone,
            @Nullable String milestoneUrl,
            @Nullable String milestoneState,
            @Nullable Instant milestoneDueOn) {
        public @Nullable CheckState currentChecks() {
            if (sha == null || !sha.equals(checked) || checks == null) return null;
            return runs != null && sha.equals(runs.sha()) ? runs.effectiveState(checks) : checks;
        }
    }

    enum Role {
        AUTHOR,
        ASSIGNEE,
        MERGED_BY,
        CLOSED_BY
    }

    record Involved(Role role, Account account) {}

    record Label(long id, String name, String color) {}

    enum Standing {
        CHANGES_REQUESTED,
        APPROVED,
        COMMENTED,
        REQUESTED
    }

    /** @param requestedAt when a review was asked; null without a request, or if the tool did not say when */
    record Reviewer(
            Account account,
            Standing standing,
            @Nullable Instant requestedAt,
            @Nullable Account requestedBy) {}

    record TeamRequest(
            long id,
            String name,
            @Nullable String slug,
            @Nullable Instant requestedAt,
            @Nullable Account requestedBy) {}

    record CommitAuthor(
            String sha, boolean erased, @Nullable Account account) {}

    /**
     * @param id names the row, such as {@code review:12}
     * @param kind a name of {@code ActivityKind}
     * @param threadId the discussion on lines that a comment belongs to
     * @param decision the state of a review that still counts
     */
    record Event(
            String id,
            String kind,
            Instant at,
            @Nullable Account actor,
            @Nullable String body,
            @Nullable String path,
            @Nullable Integer line,
            @Nullable String threadId,
            @Nullable String decision,
            @Nullable String url) {}

    /**
     * @param threadId the tool's id of the discussion, which the Mentor reads too, or the id of the row if the tool gave
     *     none; null until the discussion of the comment is known
     * @param root whether the comment started its discussion
     * @param side LEFT or RIGHT
     */
    record Reply(
            @Nullable String threadId,
            @Nullable Boolean resolved,
            @Nullable Boolean outdated,
            long id,
            Instant at,
            String body,
            @Nullable String url,
            Account author,
            boolean root,
            @Nullable String path,
            @Nullable String side,
            @Nullable String startSide,
            @Nullable String sha,
            @Nullable Integer line,
            @Nullable Integer startLine,
            @Nullable String originalSha,
            @Nullable Integer originalLine,
            @Nullable Integer originalStartLine) {}
}
