package de.tum.cit.aet.hephaestus.reviews.handler;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.job.FeedbackProducerReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJob;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobAssignments;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmissionReceipt;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackProducer;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewProducerPin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSealed;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewHandoff;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedTeamReviewHandoff;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamResults;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.TeamItems;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Chooses the producer of a sealed item review once, and pins it on the review (ADR 0160). Every later seal of the
 * review takes the pin. The mentor produces for the one person whom all practices of the review concern, when that
 * person qualifies: the author of a pull or merge request or of an issue, or the reviewer of a pull request review. For
 * an issue and a pull request review it writes only that person's private feedback. Any other review of a pull or merge
 * request goes to its work place, whose mentor inbox gets the review's one reference (ADR 0160, amendment of
 * 2026-12-08). Any other review of an issue or a pull request review gets only its observations. A scan, a backfill,
 * and a review of a file, a repository, a chat thread or a document get only their observations (ADR 0160, amendment of
 * 2026-12-14). Every other review of a person's work stays LEGACY until its route ships. That person qualifies with a
 * linked, active account that made an explicit AI choice, a current, visible membership, and a write fence that admits
 * them. Comments on the work do not count: the feedback gate applies them to the mentor's copy on the work.
 *
 * <p>Team work never takes a producer of ADR 0160 (ADR 0165). The team mentor produces only for a requested review for
 * the work's own team, in a workspace with the team mentor on whose course rule permits team work to reach a model (ADR
 * 0165 § Update — 2026-11-27, open points). It reads no member's AI choice. Every other review of team work gets only
 * its observations. A review for a team that gets only its observations records why, once, for the team.
 */
@Component
@ConditionalOnServerRole
@NamedInterface(name = "admission", propagate = false)
public class FeedbackProducerSelection {
    private static final Logger log = LoggerFactory.getLogger(FeedbackProducerSelection.class);
    /** The one item kind with a work place in 1.0: a GitHub pull request or a GitLab merge request. */
    public static final ItemKind PULL_REQUEST = new ItemKind("scm.pull_request");

    private static final ItemKind PULL_REQUEST_REVIEW = new ItemKind("scm.pull_request_review");

    private static final ItemKind ISSUE = new ItemKind("scm.issue");

    /** The item kinds of a person's own work, whose review that person's mentor can take. */
    private static final Set<ItemKind> MENTOR_KINDS = Set.of(PULL_REQUEST, PULL_REQUEST_REVIEW, ISSUE);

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

    private final FeedbackProducerProperties properties;
    private final ReviewProducerPin pins;
    private final ReviewJobAssignments assignments;
    private final SealedReviewHandoff intake;
    private final ApplicationEventPublisher events;
    private final ReviewSnapshotQuery reviews;
    private final WorkspaceLocks workspaceLocks;
    private final TeamItems teamItems;
    private final SealedTeamReviewHandoff teams;
    private final TeamFeedbackPort teamFeedback;
    private final TeamAiPermission teamAi;
    private final TeamResults teamResults;

    FeedbackProducerSelection(
            FeedbackProducerProperties properties,
            ReviewProducerPin pins,
            ReviewJobAssignments assignments,
            SealedReviewHandoff intake,
            ApplicationEventPublisher events,
            ReviewSnapshotQuery reviews,
            WorkspaceLocks workspaceLocks,
            TeamItems teamItems,
            SealedTeamReviewHandoff teams,
            TeamFeedbackPort teamFeedback,
            TeamAiPermission teamAi,
            TeamResults teamResults) {
        this.properties = properties;
        this.pins = pins;
        this.assignments = assignments;
        this.intake = intake;
        this.events = events;
        this.reviews = reviews;
        this.workspaceLocks = workspaceLocks;
        this.teamItems = teamItems;
        this.teams = teams;
        this.teamFeedback = teamFeedback;
        this.teamAi = teamAi;
        this.teamResults = teamResults;
        if (properties.isAllowMentorBeforeAdviceErasure())
            log.warn("A seal may choose the mentor before the release that opens it: for a synthetic proof environment"
                    + " only");
    }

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
                || review.origin() == ReviewOrigin.TRIAL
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
     * holds this one. A review whose work now belongs to another team, or to none, links nothing: the table's rule
     * would refuse the row, and that state is legal ({@link TeamHold.Locked} answers it with {@code NO_CURRENT_TEAM}).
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
        return decide(job, review, admissionDigest);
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
            Stream.concat(MENTOR_KINDS.stream(), OBSERVATIONS_KINDS.stream()).collect(Collectors.toUnmodifiableSet());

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

    private Choice decide(ReviewJob job, ReviewSnapshot review, String admissionDigest) {
        if (!properties.isAllowMentorBeforeAdviceErasure()) return legacy(FeedbackProducerReason.GATE_CLOSED);
        if (!properties.getMentorWorkspaceIds().contains(job.getWorkspaceId()))
            return legacy(FeedbackProducerReason.NOT_SELECTED);
        var assigned = assignments.load(job);
        var kind = review.item().kind();
        boolean onWork = PULL_REQUEST.equals(kind);
        // The review of a pull request review concerns the reviewer, who wrote it. Any other review concerns the
        // author.
        var subject = PULL_REQUEST_REVIEW.equals(kind) ? AboutRole.REVIEWER : AboutRole.AUTHOR;
        // A practice about another role has a private destination with no cutover yet.
        if (assigned.stream()
                .map(assignment -> assignment.practice().definition().about())
                .anyMatch(about -> about != null && about != subject))
            return legacy(FeedbackProducerReason.UNSUPPORTED_ROUTE);
        var people = assigned.stream()
                .filter(assignment -> assignment.practice().definition().about() == subject)
                .map(assignment -> assignment.developerId())
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (people.isEmpty())
            return withoutPerson(job, review, admissionDigest, onWork, FeedbackProducerReason.NO_LINKED_AUTHOR);
        if (people.size() > 1)
            return withoutPerson(job, review, admissionDigest, onWork, FeedbackProducerReason.SEVERAL_AUTHORS);
        var outcome = intake.admit(new SealedReviewHandoff.SealedReview(
                job.getWorkspaceId(),
                job.getReviewId(),
                job.getId(),
                people.getFirst(),
                admissionDigest,
                Instant.now()));
        return switch (outcome) {
            case SealedReviewHandoff.Outcome.Admitted ignored ->
                new Choice(FeedbackProducer.MENTOR, FeedbackProducerReason.OWNER_BOUND);
            // The review has an event for another owner already, so the work place's would mismatch too.
            case SealedReviewHandoff.Outcome.Refused(SealedReviewHandoff.Refusal refusal)
            when refusal == SealedReviewHandoff.Refusal.EVENT_MISMATCH ->
                onWork
                        ? new Choice(FeedbackProducer.WORK_PLACE, FeedbackProducerReason.EVENT_MISMATCH)
                        : observations(FeedbackProducerReason.EVENT_MISMATCH);
            case SealedReviewHandoff.Outcome.Refused refused ->
                withoutPerson(job, review, admissionDigest, onWork, reason(refused.reason()));
        };
    }

    /**
     * A review that no one person's mentor takes. A pull or merge request still has its work place. An issue and a pull
     * request review take no comment, so such a review has nothing left to write and keeps only its observations.
     */
    private Choice withoutPerson(
            ReviewJob job,
            ReviewSnapshot review,
            String admissionDigest,
            boolean onWork,
            FeedbackProducerReason reason) {
        return onWork ? workPlace(job, review, admissionDigest, reason) : observations(reason);
    }

    /**
     * The work place produces, and only through the mentor's decision on the reference that this writes to its inbox. A
     * refused reference records its reason on the job instead of the route's, and nothing reaches the work: no
     * composition starts without a reference.
     */
    private Choice workPlace(
            ReviewJob job, ReviewSnapshot review, String admissionDigest, FeedbackProducerReason reason) {
        var admitted = intake.admitWorkPlace(new SealedReviewHandoff.SealedWorkPlaceReview(
                job.getWorkspaceId(),
                job.getReviewId(),
                job.getId(),
                review.item().itemId(),
                admissionDigest,
                Instant.now()));
        return new Choice(
                FeedbackProducer.WORK_PLACE,
                admitted instanceof SealedReviewHandoff.WorkPlaceAdmission.Admitted
                        ? reason
                        : FeedbackProducerReason.EVENT_MISMATCH);
    }

    private static FeedbackProducerReason reason(SealedReviewHandoff.Refusal refusal) {
        return switch (refusal) {
            case OWNER_REFUSED -> FeedbackProducerReason.OWNER_REFUSED;
            case AUTHOR_INACTIVE -> FeedbackProducerReason.AUTHOR_INACTIVE;
            case AUTHOR_NOT_MEMBER -> FeedbackProducerReason.AUTHOR_NOT_MEMBER;
            case AUTHOR_NOT_CONSENTING -> FeedbackProducerReason.AUTHOR_NOT_CONSENTING;
            case EVENT_MISMATCH -> FeedbackProducerReason.EVENT_MISMATCH;
        };
    }

    private static Choice legacy(FeedbackProducerReason reason) {
        return new Choice(FeedbackProducer.LEGACY, reason);
    }

    private static Choice observations(FeedbackProducerReason reason) {
        return new Choice(FeedbackProducer.OBSERVATIONS, reason);
    }
}
