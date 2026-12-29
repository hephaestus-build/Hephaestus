package de.tum.cit.aet.hephaestus.reviews.job;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunRef;
import de.tum.cit.aet.hephaestus.agentruns.run.RunOwner;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.context.AttemptCopyReceipts;
import de.tum.cit.aet.hephaestus.reviews.handler.spi.JobPreparationException;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobRepository.ReviewedPerson;
import de.tum.cit.aet.hephaestus.reviews.metrics.PracticeMetrics;
import de.tum.cit.aet.hephaestus.reviews.review.SavedTrialInputs;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewJobStatus;
import de.tum.cit.aet.hephaestus.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.EndReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingAnswer.WaitReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.ServingUse;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The one rule that says whether a review may start and, before each step, whether it may go on. The claim, the recheck
 * at a boundary and the send of a model call all ask it. It asks for the people whose work the review reads, and not for
 * who started the review.
 *
 * <p>It does not ask for the scope, the newer events of the work, the budget or a ready model. {@code ReviewStart} and
 * the claim ask for these once, before the start.
 */
@Component
@ConditionalOnServerRole
public class ReviewPermission {
    private final ReviewJobRepository jobs;
    private final ReviewJobAssignments assignments;
    private final ReviewMemberAiPolicy policy;
    private final Members members;
    private final AttemptCopyReceipts receipts;
    private final MeterRegistry meters;

    public ReviewPermission(
            ReviewJobRepository jobs,
            ReviewJobAssignments assignments,
            ReviewMemberAiPolicy policy,
            Members members,
            AttemptCopyReceipts receipts,
            MeterRegistry meters) {
        this.jobs = jobs;
        this.assignments = assignments;
        this.policy = policy;
        this.members = members;
        this.receipts = receipts;
        this.meters = meters;
        // Every series exists before the first answer, so an increase shows it.
        for (String form : List.of("plain", "held"))
            for (String answer : List.of("go", "busy", "wait", "end", "failed")) timer(form, answer);
    }

    /** The answer, with the reason that Reviews records for an end. */
    public sealed interface Decision {
        RunOwner.Answer answer();
    }

    public record May(Set<DataHandlingTier> models) implements Decision {
        @Override
        public RunOwner.Answer answer() {
            return new RunOwner.Go(models);
        }
    }

    public record Later(WaitReason reason) implements Decision {
        @Override
        public RunOwner.Answer answer() {
            return new RunOwner.Wait(reason);
        }
    }

    /** @param cause what every reader may learn, or null */
    public record Never(Why why, @Nullable EndReason cause) implements Decision {
        @Override
        public RunOwner.Answer answer() {
            return new RunOwner.End(cause);
        }
    }

    public enum Why {
        /**
         * The run drives no review job, the work of the job is no longer there, or an erasure removed the member who asked
         * for the board review.
         */
        GONE,
        /** The review reads the work or the words of a person who is being removed or was removed. */
        ERASED,
        /** No owner can tell whose words a source holds. */
        UNATTRIBUTED,
        /** The member who asked for the board review is a member no more. */
        REQUESTER_LEFT,
        BOARD_REVIEWS_OFF,
        /** What a person chose for AI, or that they chose nothing. It is private. */
        AI_CHOICE,
        /** An admin hid each person whose work the review would read, before the review started. */
        HIDDEN,
        /** The workspace or a person of the review ended it: {@link Never#cause} names the reason. */
        NOT_SERVED
    }

    /**
     * Whether the review may go on now, without a lock.
     *
     * @throws ReviewMemberAiPolicy.BoardSwitchUnreadable when the board review switch could not be read
     */
    public Decision ask(AgentRunRef run) {
        return timed(
                "plain", () -> decide(run, new Reads(members::mayServe, policy::isJobHeld, policy::permitsSharedWork)));
    }

    /**
     * As {@link #ask}, for a step of a claim that only withholds feedback. The claim calls no model, so what keeps the
     * models from the work does not end it: that is the cause that it records. Every other reason still ends it.
     */
    Decision askToWithhold(AgentRunRef run) {
        return timed("plain", () -> decide(run, new Reads(members::mayServe, policy::isJobHeld, null)));
    }

    /**
     * As {@link #ask}, for a claim: a board review switch that could not be read leaves the claim's transaction usable, so that
     * the claim can put its run back.
     */
    Decision askBeforeClaim(AgentRunRef run) {
        return timed(
                "plain", () -> decide(run, new Reads(members::mayServe, policy::isJobHeld, this::boardPermittedApart)));
    }

    /** A read in a transaction of its own. Also a connection that it could not get is no answer. */
    private boolean boardPermittedApart(long workspaceId, UUID reviewId) {
        try {
            return !policy.refusesBoardReview(workspaceId, reviewId);
        } catch (ReviewMemberAiPolicy.BoardSwitchUnreadable unreadable) {
            throw unreadable;
        } catch (RuntimeException failure) {
            throw new ReviewMemberAiPolicy.BoardSwitchUnreadable(failure);
        }
    }

    /**
     * As {@link #ask}, and the answer holds until the caller's transaction ends. It takes the copy fence, the review, its
     * job, and then the rows of {@link Members#mayServeHeld}, all shared, and waits for none of them. It reads all on
     * the caller's connection, except a saved case and the reader list of its repository.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Decision askHeld(AgentRunRef run) {
        return timed(
                "held",
                () -> holds(run)
                        ? decide(
                                run,
                                new Reads(
                                        members::mayServeHeld, policy::isJobHeldInSnapshot, policy::permitsSharedWork))
                        : new Later(WaitReason.BUSY));
    }

    /**
     * The reads that differ between the forms of the question.
     *
     * @param boardPermitted null when the run calls no model, so that no rule about models counts
     */
    private record Reads(
            Function<Members.Work, ServingAnswer> serving,
            Predicate<UUID> jobHeld,
            @Nullable BiPredicate<Long, UUID> boardPermitted) {}

    private boolean holds(AgentRunRef run) {
        if (!receipts.tryHoldCopyAdmission()) return false;
        // A row that a lock leaves out is changing now, or it does not exist: the rule then finds no job.
        return (jobs.shareParentByRunOrSkip(run.id(), run.workspaceId()).isPresent()
                        && jobs.shareByRunOrSkip(run.id(), run.workspaceId()).isPresent())
                || jobs.findIdByRun(run.id(), run.workspaceId()).isEmpty();
    }

    private Decision decide(AgentRunRef run, Reads reads) {
        var job = jobs.findCallByRun(run.id(), run.workspaceId()).orElse(null);
        if (job == null) return new Never(Why.GONE, null);
        // A job under erasure is refused before its assignments are read: erasure can remove its review first.
        if (reads.jobHeld().test(job.id())) return new Never(Why.ERASED, null);
        var state = assignments.caseState(job.workspaceId(), job.reviewId());
        // The claim applies the time limit for a refused tool. A running job cannot send work while it is refused.
        if (state == SavedTrialInputs.State.PAUSED
                || state == SavedTrialInputs.State.LIVE_PAUSED
                || (state == SavedTrialInputs.State.REFUSED && job.status() != ReviewJobStatus.QUEUED))
            return new Later(WaitReason.PAUSED);
        if (state == SavedTrialInputs.State.GONE) return new Never(Why.GONE, null);
        List<ReviewAssignmentSnapshot> assigned;
        try {
            assigned = assignments.load(job.workspaceId(), job.reviewId(), job.input());
        } catch (JobPreparationException unavailable) {
            // The work or a practice of the job is no longer there, so nothing says any more whose words it reads.
            return new Never(Why.GONE, null);
        }
        var suppressed = policy.suppressedAssignment(job.workspaceId(), job.reviewId(), assigned);
        if (suppressed != null)
            return new Never(
                    suppressed == ReviewJobCancellationReason.PERSON_ATTRIBUTION_UNKNOWN
                            ? Why.UNATTRIBUTED
                            : Why.ERASED,
                    null);
        if (policy.requesterLeft(job.workspaceId(), job.reviewId())) return new Never(Why.REQUESTER_LEFT, null);

        var reviewed = jobs.findReviewedPeople(run.id(), run.workspaceId());
        if (reviewed.isEmpty()) return new Never(Why.GONE, null);
        // First, because the held form locks the rows here that the rest of the rule reads.
        var served = served(run.workspaceId(), reviewed, reads.serving());
        if (served instanceof ServingAnswer.Wait(var reason) && reason == WaitReason.BUSY) return new Later(reason);
        var boardPermitted = reads.boardPermitted();
        if (boardPermitted == null)
            return withoutModels(served, reviewed.getFirst(), run.workspaceId(), reads.serving());
        if (!boardPermitted.test(job.workspaceId(), job.reviewId()))
            return new Never(Why.BOARD_REVIEWS_OFF, EndReason.BOARD_REVIEWS_OFF);
        if (!policy.permitsAi(job.workspaceId(), job.reviewId(), assigned)) return new Never(Why.AI_CHOICE, null);
        return switch (served) {
            case ServingAnswer.Go(var models) -> {
                var allowed = EnumSet.copyOf(models);
                allowed.retainAll(policy.modelsOfRequester(job.workspaceId(), job.reviewId()));
                allowed.retainAll(policy.modelsOfPlace(job.configSnapshot()));
                yield allowed.isEmpty() ? new Never(Why.AI_CHOICE, null) : new May(Set.copyOf(allowed));
            }
            case ServingAnswer.Wait(var reason) -> new Later(reason);
            case ServingAnswer.End end -> never(end);
        };
    }

    private static Never never(ServingAnswer.End end) {
        return switch (end) {
            case ServingAnswer.PrivateEnd _ -> new Never(Why.AI_CHOICE, null);
            case ServingAnswer.Ended(var reason) ->
                new Never(
                        switch (reason) {
                            case BOARD_REVIEWS_OFF -> Why.BOARD_REVIEWS_OFF;
                            case NOT_REVIEWED -> Why.HIDDEN;
                            default -> Why.NOT_SERVED;
                        },
                        reason);
        };
    }

    /** The answer of {@link Members}, less what it says about models. */
    private static Decision withoutModels(
            ServingAnswer served, ReviewedPerson review, long workspaceId, Function<Members.Work, ServingAnswer> ask) {
        boolean aboutModels = served instanceof ServingAnswer.End end
                && (never(end).why() == Why.AI_CHOICE || never(end).why() == Why.BOARD_REVIEWS_OFF);
        // An end about models stands before a pause or a closing of the workspace, and after every reason of a person.
        var answer = aboutModels
                ? ask.apply(new Members.Work(
                        workspaceId, new Members.Nobody(), ServingUse.STARTED_REVIEW, review.getRequestedAt()))
                : served;
        return switch (answer) {
            case ServingAnswer.Go(var models) -> new May(models);
            case ServingAnswer.Wait(var reason) -> new Later(reason);
            case ServingAnswer.End end -> never(end);
        };
    }

    /**
     * Before the first start, a review whose every assignment names a hidden person does not start. An assignment that
     * names nobody, and one person who is not hidden, keep it: admission then withholds only what is about a hidden
     * person. Every other end counts for all people together. A board review never asks for its member's place in the
     * reviews of others.
     */
    private static ServingAnswer served(
            long workspaceId, List<ReviewedPerson> reviewed, Function<Members.Work, ServingAnswer> ask) {
        var review = reviewed.getFirst();
        var people = reviewed.stream()
                .map(ReviewedPerson::getAccountId)
                .filter(Objects::nonNull)
                .collect(Collectors.toUnmodifiableSet());
        boolean board = review.getAudience() == ReviewAudience.BOARD;
        boolean mayBeHidden = !board
                && !review.getStarted()
                && !review.getBoardReview()
                && !people.isEmpty()
                && reviewed.stream().allMatch(row -> row.getAccountId() != null);
        Members.Audience audience = board
                ? new Members.Board(Objects.requireNonNull(review.getAccountId()))
                : people.isEmpty() ? new Members.Nobody() : new Members.People(people);
        var requestedAt = review.getRequestedAt();
        if (mayBeHidden && people.size() == 1)
            return ask.apply(new Members.Work(workspaceId, audience, ServingUse.REVIEW, requestedAt));
        var all = ask.apply(new Members.Work(workspaceId, audience, ServingUse.STARTED_REVIEW, requestedAt));
        if (!mayBeHidden || !(all instanceof ServingAnswer.Go)) return all;
        for (long person : people) {
            var one = ask.apply(
                    new Members.Work(workspaceId, new Members.People(Set.of(person)), ServingUse.REVIEW, requestedAt));
            if (one instanceof ServingAnswer.Go) return all;
            if (!one.equals(new ServingAnswer.Ended(EndReason.NOT_REVIEWED))) return one;
        }
        return new ServingAnswer.Ended(EndReason.NOT_REVIEWED);
    }

    private Decision timed(String form, Supplier<Decision> ask) {
        var sample = Timer.start(meters);
        String answer = "failed";
        try {
            var decision = ask.get();
            answer = switch (decision) {
                case May _ -> "go";
                case Later(var reason) -> reason == WaitReason.BUSY ? "busy" : "wait";
                case Never _ -> "end";
            };
            return decision;
        } finally {
            sample.stop(timer(form, answer));
        }
    }

    private Timer timer(String form, String answer) {
        return Timer.builder(PracticeMetrics.REVIEW_PERMISSION)
                .description("How long a review waited for the answer whether it may go on")
                .tag("form", form)
                .tag("answer", answer)
                .register(meters);
    }
}
