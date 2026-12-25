package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPlacePosts;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPostResult;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceReads;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceWrites;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceWrites.Receipt;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamFeedbackPort;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.workspaces.redaction.TeamRedactionLock;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackPlaces;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the commit of a team seal post checks and writes, in the commit's transaction after its CAS (RV3 § 4, the team
 * commit). The REVIEW kind's rules call it for a {@link Outcome.TeamReviewed}.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class TeamSealCommit {
    private final SealedReviewReads reads;
    private final TeamDecisionReads decisions;
    private final TeamGuidanceReads guidance;
    private final FeedbackModeQuery feedbackModes;
    private final StoppedPractices stoppedPractices;
    private final TeamFeedbackPort feedback;
    private final TeamPlacePosts posts;
    private final SubmittedVersions submittedVersions;
    private final Results holds;
    private final TeamGuidanceWrites writer;
    private final TeamRedactionLock redaction;

    /**
     * The advice outcomes, weakest first. A seal with several changes records the strongest: one written change is
     * written guidance, and a team that is gone outweighs every refusal of a single change.
     */
    private static final List<ReviewOutcome> ADVICE = List.of(
            ReviewOutcome.NOTHING_TO_SAY,
            ReviewOutcome.TEXT_INVALID,
            ReviewOutcome.VERSION_MOVED,
            ReviewOutcome.GATE_REFUSED,
            ReviewOutcome.OWNER_UNAVAILABLE,
            ReviewOutcome.WRITTEN);

    /** The reviews that the post rests on, which the commit holds at its position 4. */
    public List<UUID> reviews(Outcome.TeamReviewed reviewed) {
        return reviewed.post().sources().stream()
                .filter(source -> source.kind() == TeamMessageSourceKind.REVIEW)
                .map(TeamPost.Source::id)
                .distinct()
                .toList();
    }

    /**
     * Whether every row that the post rests on is still read as the call read it. A frozen, ended or replaced result
     * leaves the review out of {@link SealedReviewReads#forTeam}, and a missing result counts like a frozen one. The
     * previous review must still be the one that the call read. Each decision and guidance revision must still be
     * current: a superseded record, or a revision that a newer one replaced or that lost its text, is not. Every
     * practice that the post rests on must still let Hephaestus show its feedback unasked: one turned to
     * {@code ON_REQUEST} or {@code OFF} during the call ends the attempt with a changed basis.
     *
     * <p>The mode check takes no lock. A mode change writes only the practice's row and reads no message, so a change
     * that commits after this check leaves the post as it leaves one written just before the change: a mode applies
     * to the feedback written after it.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean basisCurrent(MentorAttempt attempt, Outcome.TeamReviewed reviewed) {
        var post = reviewed.post();
        return stillRead(
                post.workspaceId(),
                post.teamId(),
                post.reviewId(),
                post.sources().stream()
                        .collect(Collectors.groupingBy(
                                TeamPost.Source::kind, Collectors.mapping(TeamPost.Source::id, Collectors.toSet()))));
    }

    /** {@link #basisCurrent} before a call leaves, over what the call's read recorded. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean readCurrent(ReviewScope.Team team, UUID reviewId, List<BasisEdge> read) {
        return stillRead(
                team.workspaceId(),
                team.teamId(),
                reviewId,
                read.stream()
                        .collect(Collectors.groupingBy(
                                edge -> TeamMessageSourceKind.valueOf(
                                        edge.kind().name()),
                                Collectors.mapping(edge -> UUID.fromString(edge.refId()), Collectors.toSet()))));
    }

    private boolean stillRead(
            long workspace, UUID teamId, UUID reviewId, Map<TeamMessageSourceKind, Set<UUID>> sources) {
        var rows = new ArrayList<>(reads.forTeam(workspace, teamId, reviewId));
        if (rows.isEmpty()) return false;
        long teamItem = rows.getFirst().teamItemId();
        var earlier = new HashSet<>(sources.getOrDefault(TeamMessageSourceKind.REVIEW, Set.of()));
        earlier.remove(reviewId);
        if (!earlier.isEmpty()) {
            var previous = reads.previousForTeam(workspace, teamId, reviewId);
            if (previous.isEmpty() || !earlier.equals(Set.of(previous.get().reviewId()))) return false;
            rows.addAll(previous.get().results());
        }
        Set<Long> practices = new HashSet<>();
        var cited = sources.getOrDefault(TeamMessageSourceKind.RESULT, Set.of());
        var readable = new HashSet<UUID>();
        for (var row : rows) {
            readable.add(row.result().id());
            if (cited.contains(row.result().id()))
                practices.add(row.result().candidate().practiceId());
        }
        if (!readable.containsAll(cited)) return false;
        var decided = sources.getOrDefault(TeamMessageSourceKind.DECISION, Set.of());
        if (!decided.isEmpty()) {
            var heads = decisions.current(workspace, teamId, teamItem).stream()
                    .filter(head -> decided.contains(head.id()))
                    .toList();
            if (heads.size() != decided.size()) return false;
            heads.forEach(head -> practices.add(head.practiceId()));
        }
        var advised = sources.getOrDefault(TeamMessageSourceKind.ADVICE, Set.of());
        if (!advised.isEmpty()) {
            var revisions = guidance.currentForTeam(workspace, teamId).stream()
                    .filter(revision -> advised.contains(revision.revisionId()))
                    .toList();
            if (revisions.size() != advised.size()) return false;
            revisions.forEach(revision -> practices.add(revision.practiceId()));
        }
        // A resume opens the places again, but not for a review that was asked for before the stop.
        if (stoppedPractices.ofReview(workspace, reviewId).stream().anyMatch(practices::contains)) return false;
        var places = feedbackModes.effectivePlaces(workspace, practices);
        return practices.stream()
                .allMatch(practice -> places.getOrDefault(practice, FeedbackPlaces.of(FeedbackMode.OFF))
                        .allowsUnasked(FeedbackDestination.CONVERSATION));
    }

    /**
     * Writes the guidance changes of the post's reply (TEAM-GUIDANCE § 3.2) and returns the strongest outcome: {@code
     * NOTHING_TO_SAY} for no change. It runs after the commit's guards, under the commit's locks and before the post.
     * It holds every version and result that the writes and the post rest on, shared and in id order, then takes the
     * team redaction lock in shared mode once, before the first entry row: a retire takes no redaction lock of its own,
     * and a later revise or the post's message sources would otherwise take it after an entry row that a practice
     * deletion waits for. Then it writes each change, and the writer takes its entry row. The post takes the same
     * rows again and the thread last.
     *
     * <p>A change writes only over the revision that the call read, or over none: another revision current by now, or
     * a {@link Receipt.Stale} receipt, is {@code VERSION_MOVED}, and this seal does not try again. A team that is gone
     * is {@code OWNER_UNAVAILABLE}, another refusal {@code GATE_REFUSED}, a change that failed its check {@code
     * TEXT_INVALID}.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public ReviewOutcome writeGuidance(Outcome.TeamReviewed reviewed) {
        var changes = reviewed.guidance();
        if (changes.isEmpty()) return ReviewOutcome.NOTHING_TO_SAY;
        var post = reviewed.post();
        long workspace = post.workspaceId();
        UUID team = post.teamId();
        var revisions = changes.stream()
                .flatMap(change -> change instanceof TeamGuidanceChange.Revise revise
                        ? Stream.of(revise.sources())
                        : Stream.empty())
                .toList();
        var versions = new HashSet<>(ids(post, TeamMessageSourceKind.VERSION));
        var results = new HashSet<>(ids(post, TeamMessageSourceKind.RESULT));
        for (var sources : revisions) {
            sources.results().forEach(source -> {
                versions.add(source.versionId());
                results.add(source.resultId());
            });
        }
        submittedVersions.holdAll(workspace, team, versions);
        var held = holds.holdForTeam(workspace, team, results, ids(post, TeamMessageSourceKind.PROBLEM));
        if (changes.stream().anyMatch(change -> !(change instanceof TeamGuidanceChange.Invalid))) {
            redaction.share(TeamRedactionLock.Taker.TEAM_GUIDANCE_WRITER);
        }
        // Retired and stale guidance is not current: the call read none for its practice, and a revise renews it.
        // This read and each version() read are two statements, not one snapshot. The commit holds the team's owner
        // row, so no other seal of this team writes between them. The writer checks the version again under the
        // entry's lock, so a write from any other caller ends as Stale.
        Map<Long, UUID> current = guidance.currentForTeam(workspace, team).stream()
                .collect(Collectors.toMap(
                        TeamGuidanceReads.TeamGuidanceSince::practiceId,
                        TeamGuidanceReads.TeamGuidanceSince::revisionId));
        ReviewOutcome strongest = ReviewOutcome.NOTHING_TO_SAY;
        for (var change : changes.stream()
                .sorted(Comparator.comparingLong(TeamSealCommit::order))
                .toList()) {
            var written = write(workspace, team, change, current, held);
            if (ADVICE.indexOf(written) > ADVICE.indexOf(strongest)) strongest = written;
        }
        return strongest;
    }

    /** The writes take entry rows in practice order. An invalid change takes none, so its place does not matter. */
    private static long order(TeamGuidanceChange change) {
        return switch (change) {
            case TeamGuidanceChange.Revise revise -> revise.practiceId();
            case TeamGuidanceChange.Retire retire -> retire.practiceId();
            case TeamGuidanceChange.Invalid _ -> Long.MIN_VALUE;
        };
    }

    /** @param current each practice's current revision; a practice without one is absent */
    private ReviewOutcome write(
            long workspace,
            UUID team,
            TeamGuidanceChange change,
            Map<Long, UUID> current,
            Map<UUID, Results.Held> held) {
        Receipt receipt;
        switch (change) {
            case TeamGuidanceChange.Invalid _ -> {
                return ReviewOutcome.TEXT_INVALID;
            }
            case TeamGuidanceChange.Revise revise -> {
                if (!Objects.equals(current.get(revise.practiceId()), revise.seen()))
                    return ReviewOutcome.VERSION_MOVED;
                receipt = writer.revise(
                        workspace,
                        team,
                        revise.practiceId(),
                        revise.text(),
                        version(workspace, team, revise.practiceId()),
                        revise.sources(),
                        held);
            }
            case TeamGuidanceChange.Retire retire -> {
                if (!Objects.equals(current.get(retire.practiceId()), retire.seen()))
                    return ReviewOutcome.VERSION_MOVED;
                receipt = writer.retire(
                        workspace,
                        team,
                        retire.practiceId(),
                        retire.reason(),
                        version(workspace, team, retire.practiceId()));
            }
        }
        return switch (receipt) {
            case Receipt.Written _ -> ReviewOutcome.WRITTEN;
            case Receipt.Stale _ -> ReviewOutcome.VERSION_MOVED;
            case Receipt.Refused(TeamGuidanceWrites.Reason reason) ->
                reason == TeamGuidanceWrites.Reason.TEAM_GONE
                        ? ReviewOutcome.OWNER_UNAVAILABLE
                        : ReviewOutcome.GATE_REFUSED;
        };
    }

    /** The entry's version that the write expects: the writer checks it again under the entry's lock. */
    private long version(long workspace, UUID team, long practiceId) {
        return writer.priorForTeam(workspace, team, practiceId)
                .map(TeamGuidanceWrites.Prior::version)
                .orElse(0L);
    }

    private static List<UUID> ids(TeamPost post, TeamMessageSourceKind kind) {
        return post.sources().stream()
                .filter(source -> source.kind() == kind)
                .map(TeamPost.Source::id)
                .distinct()
                .toList();
    }

    /**
     * Records the team feedback as delivered, and the post last: the thread is the commit's last lock. The packet's
     * read already recorded the basis. The post checks, after {@link #writeGuidance}, that every row it rests on still
     * stands by the rule that admits a team message's source. A guidance revision that this commit replaced or retired
     * still stands, because it keeps its text.
     *
     * @throws IllegalStateException when the post is not the request's, or the discussion holds other feedback
     * @throws TeamPlacePosts.SourceNotStanding when a row that the post rests on no longer stands
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void committed(MentorRequest request, MentorAttempt attempt, Outcome.TeamReviewed reviewed) {
        var post = reviewed.post();
        if (!post.requestId().equals(request.getId()) || !post.reviewId().equals(request.getReviewId())) {
            throw new IllegalStateException("A seal post answers its own request and review");
        }
        feedback.delivered(post.workspaceId(), Objects.requireNonNull(request.getReviewId()));
        switch (posts.post(post)) {
            case TeamPostResult.Written _, TeamPostResult.AlreadyPosted _ -> {}
            case TeamPostResult.Conflict _ ->
                throw new IllegalStateException(
                        "The discussion of review " + post.reviewId() + " holds other feedback");
            case TeamPostResult.Busy _ -> throw new IllegalStateException("A waiting post never answers busy");
        }
    }
}
