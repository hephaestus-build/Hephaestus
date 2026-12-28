package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.FeedbackProducerReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSealed;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedTeamReviewHandoff;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamResults;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.TeamItems;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A review of a person's work uses the review's own writer. Backfills, files, repositories, documents,
 * chat threads and private reviews of captured boards keep observations only.
 *
 * <p>Team work never takes a producer of ADR 0160 (ADR 0165). The team mentor produces only for a requested review for
 * the work's own team, in a workspace with the team mentor on whose course rule permits team work to reach a model (ADR
 * 0165 § Update — 2026-11-27, open points). It reads no member's AI choice. Every other review of team work gets only
 * its observations. A review for a team that gets only its observations records why, once, for the team.
 */
@RequiredArgsConstructor
@Component
@ConditionalOnServerRole
@NamedInterface(name = "admission", propagate = false)
public class FeedbackProducerSelection {
    private static final Set<ItemKind> FEEDBACK_KINDS = Set.of(
            new ItemKind("scm.pull_request"), new ItemKind("scm.pull_request_review"), new ItemKind("scm.issue"));

    public record Choice(FeedbackProducer producer, FeedbackProducerReason reason) {}

    /** What a seal holds for a team before it holds the submitted version (RV1-DESIGN.md, the team seal lock order). */
    public sealed interface TeamHold {
        /** No team rule applies: the review is pinned, it is no item review, or its work is no team work. */
        TeamHold NONE = new None();

        record None() implements TeamHold {}

        /** Team work that the team mentor does not take, before any lock; {@code forTeam} when a team reads it. */
        record Refused(FeedbackProducerReason reason, boolean forTeam) implements TeamHold {}

        /** The team that reads the review, with its current members locked until the seal commits. */
        record Locked(UUID teamId, List<Long> members) implements TeamHold {}
    }

    private final ReviewProducerPin pins;
    private final ReviewAssignmentQuery assignments;
    private final ApplicationEventPublisher events;
    private final ReviewSnapshotQuery reviews;
    private final WorkspaceLocks workspaceLocks;
    private final TeamItems teamItems;
    private final SealedTeamReviewHandoff teams;
    private final TeamFeedbackPort teamFeedback;
    private final TeamAiPermission teamAi;
    private final TeamResults teamResults;

    /**
     * The first step of a seal after its copy fence, before the submitted version, the review and the job. For a first
     * seal of a requested review of team work for a team, in a workspace with the team mentor on whose rule permits
     * team work, it locks the team's members. The review, its audience and its origin are read with no lock: each is
     * set once, when the review is written, and a pin, once set, never changes. The workspace's switch and its rule for
     * team AI are read under the workspace's share lock, so a change of either waits for the seal.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public TeamHold holdTeam(long workspaceId, UUID reviewId) {
        if (pins.pinned(workspaceId, reviewId).isPresent()) return TeamHold.NONE;
        // A projection, never the entity: the seal's first load of the review must be the one under its lock.
        var review = reviews.audienceFacts(workspaceId, reviewId).orElse(null);
        if (review == null
                || review.kind() != ReviewKind.ITEM
                || PERSON_WORK_KINDS.contains(review.item().kind())) return TeamHold.NONE;
        var team = Optional.ofNullable(review.audienceTeamId());
        // The workspace's share lock first: a change of its team mentor switch, which is its rule for team AI, then
        // waits for this seal, and the rule below reads the committed switch.
        if (!workspaceLocks.holdActive(workspaceId))
            return new TeamHold.Refused(FeedbackProducerReason.TEAM_MENTORING_OFF, team.isPresent());
        if (team.isEmpty()) return new TeamHold.Refused(FeedbackProducerReason.NOT_TEAM_AUDIENCE, false);
        if (review.origin() != ReviewOrigin.REQUEST)
            return new TeamHold.Refused(FeedbackProducerReason.NOT_REQUESTED, true);
        if (!teamAi.permitsTeamWork(workspaceId))
            return new TeamHold.Refused(FeedbackProducerReason.TEAM_AI_NOT_PERMITTED, true);
        return new TeamHold.Locked(team.get(), teams.lockMembers(workspaceId, team.get()));
    }

    /**
     * Links what the seal wrote to the team that reads the review, when that team is also the team of the work. The
     * audience is read under the seal's review lock and never changes after it is written; a seal that holds a team
     * holds this one. A review whose work now belongs to another team, or to none, links nothing.
     * The writer would refuse the row, and that state is legal ({@link TeamHold.Locked} answers it with {@code NO_CURRENT_TEAM}).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void linkTeamResults(ReviewJob job, AdmissionReceipt receipt, TeamHold team) {
        var audience = reviews.audienceTeamId(job.getWorkspaceId(), job.getReviewId());
        if (team instanceof TeamHold.Locked locked
                && !audience.map(locked.teamId()::equals).orElse(false))
            throw new IllegalStateException("The seal holds another team than the review's audience");
        if (audience.isEmpty()) return;
        var sourceId = reviews.find(job.getWorkspaceId(), job.getReviewId())
                .map(review -> review.item().sourceId())
                .orElse(null);
        if (sourceId == null
                || !teamItems.teamOf(job.getWorkspaceId(), sourceId).equals(audience)) return;
        teamResults.link(job.getWorkspaceId(), audience.get(), receipt.resultIds());
    }

    /**
     * In the seal's transaction, which holds the review's write lock, has the admission's digest and took {@code team}
     * from {@link #holdTeam} first.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Choice choose(ReviewJob job, ReviewSnapshot review, String admissionDigest, TeamHold team) {
        var pinned = pins.pinned(job.getWorkspaceId(), job.getReviewId());
        if (pinned.isPresent()) return chosen(job, new Choice(pinned.get(), FeedbackProducerReason.INHERITED));
        var choice = route(job, review, admissionDigest, team);
        pins.pin(job.getWorkspaceId(), job.getReviewId(), choice.producer());
        // The record's database rule reads the pin, so it follows it. The mentor records a TEAM review's outcome.
        if (choice.producer() == FeedbackProducer.OBSERVATIONS && forTeam(team))
            teamFeedback.withheld(job.getWorkspaceId(), job.getReviewId(), choice.reason());
        return chosen(job, choice);
    }

    /**
     * The producer of a seal that stores nothing because its submitted version ended: the review's pin, or {@code
     * OBSERVATIONS}, which composes no feedback. It records nothing for the team: the version is gone.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Choice observationsOnly(ReviewJob job, TeamHold team) {
        var pinned = pins.pinned(job.getWorkspaceId(), job.getReviewId());
        if (pinned.isPresent()) return chosen(job, new Choice(pinned.get(), FeedbackProducerReason.INHERITED));
        pins.pin(job.getWorkspaceId(), job.getReviewId(), FeedbackProducer.OBSERVATIONS);
        return chosen(
                job,
                new Choice(
                        FeedbackProducer.OBSERVATIONS,
                        switch (team) {
                            case TeamHold.Refused refused -> refused.reason();
                            case TeamHold.Locked ignored -> FeedbackProducerReason.NO_CURRENT_TEAM;
                            case TeamHold.None ignored -> FeedbackProducerReason.TEAM_MENTORING_OFF;
                        }));
    }

    /**
     * Announces the choice, so a listener counts and logs it once the seal that made it commits: a seal that rolls back
     * chose nothing. Each seal announces once, also a later seal of a pinned review, which takes the pin with the reason
     * {@code inherited}.
     */
    private Choice chosen(ReviewJob job, Choice choice) {
        events.publishEvent(new ReviewProducerChosen(
                job.getId(), job.getReviewId(), job.getWorkspaceId(), choice.producer(), choice.reason()));
        return choice;
    }

    /** Hands the sealed review to its producer's listeners, once the seal kept its inputs and saved the job. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void handOff(ReviewJob job) {
        events.publishEvent(new ReviewSealed(job.getReviewId(), job.getWorkspaceId(), job.getId()));
    }

    /**
     * Work that takes no feedback gets only its observations, before any other rule (ADR 0160, amendment of
     * 2026-12-14). A backfill never delivers, whatever its work is, so its reason comes first. A file or a repository is
     * reviewed only as operational work, and a chat thread or a document has no feedback route (ADR 0160, route
     * table). A scan never comes here: its seal sets {@code SCAN} on its job.
     */
    private Choice route(ReviewJob job, ReviewSnapshot review, String admissionDigest, TeamHold team) {
        var kind = review.item().kind();
        if (!PERSON_WORK_KINDS.contains(kind)) return decideTeam(job, review, admissionDigest, team);
        if (review.origin() == ReviewOrigin.BACKFILL) return observations(FeedbackProducerReason.BACKFILL);
        if (OBSERVATIONS_KINDS.contains(kind)) return observations(FeedbackProducerReason.NO_FEEDBACK_ROUTE);
        // The composer reads the whole review. Its private draft must have only one possible recipient.
        if (assignments.people(job.getWorkspaceId(), job.getReviewId()).size() > 1)
            return observations(FeedbackProducerReason.SEVERAL_AUTHORS);
        return new Choice(FeedbackProducer.LEGACY, FeedbackProducerReason.GATE_CLOSED);
    }

    /** The kinds of a person's own work that take no feedback: each review of one gets only its observations. */
    private static final Set<ItemKind> OBSERVATIONS_KINDS = Set.of(
            new ItemKind("scm.file"),
            new ItemKind("scm.repository"),
            new ItemKind("docs.document"),
            new ItemKind("chat.thread"),
            // A private review of a captured board shows its observations to the member who asked, and nothing more.
            new ItemKind(ItemKind.CAPTURED_BOARD));

    /**
     * The item kinds of a person's own work, which skip the team rule. Any other kind, such as a team's submitted
     * version (ADR 0165), fails closed: it gets only its sealed observations until the team's mentor can produce for it.
     */
    private static final Set<ItemKind> PERSON_WORK_KINDS =
            Stream.concat(FEEDBACK_KINDS.stream(), OBSERVATIONS_KINDS.stream()).collect(Collectors.toUnmodifiableSet());

    private Choice decideTeam(ReviewJob job, ReviewSnapshot review, String admissionDigest, TeamHold team) {
        return switch (team) {
            // A kind that no producer composes for, and a team rule that refused before any lock.
            case TeamHold.None ignored -> observations(FeedbackProducerReason.TEAM_MENTORING_OFF);
            case TeamHold.Refused refused -> observations(refused.reason());
            case TeamHold.Locked locked -> {
                // A removed, foreign or unknown team has no locked member.
                var sourceId = review.item().sourceId();
                Optional<UUID> itemTeam =
                        sourceId == null ? Optional.empty() : teamItems.teamOf(job.getWorkspaceId(), sourceId);
                if (locked.members().isEmpty() || !itemTeam.equals(Optional.of(locked.teamId())))
                    yield observations(FeedbackProducerReason.NO_CURRENT_TEAM);
                var outcome = teams.admitTeam(new SealedTeamReviewHandoff.SealedTeamReview(
                        job.getWorkspaceId(),
                        job.getReviewId(),
                        job.getId(),
                        locked.teamId(),
                        admissionDigest,
                        Instant.now()));
                yield outcome instanceof SealedTeamReviewHandoff.TeamAdmission.Admitted
                        ? new Choice(FeedbackProducer.TEAM, FeedbackProducerReason.TEAM_BOUND)
                        : observations(FeedbackProducerReason.EVENT_MISMATCH);
            }
        };
    }

    private static boolean forTeam(TeamHold team) {
        return switch (team) {
            case TeamHold.None ignored -> false;
            case TeamHold.Refused refused -> refused.forTeam();
            case TeamHold.Locked ignored -> true;
        };
    }

    private static Choice observations(FeedbackProducerReason reason) {
        return new Choice(FeedbackProducer.OBSERVATIONS, reason);
    }
}
