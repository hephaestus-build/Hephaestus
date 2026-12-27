package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageSourceKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPlacePosts;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPost;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamPostResult;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceReads;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceWrites;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceWrites.Receipt;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackPlaces;
import de.tum.cit.aet.hephaestus.reviews.spi.AdmittedResultSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultCandidate;
import de.tum.cit.aet.hephaestus.reviews.spi.Results;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.PreviousTeamReview;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.SealedTeamResult;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamFeedbackPort;
import de.tum.cit.aet.hephaestus.workspaces.redaction.TeamRedactionLock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;

/** The checks and writes of a team seal post's commit (RV3 V24, V40, § 4 the team commit; #5617 note 3). */
@Tag("unit")
class TeamSealCommitTest {
    private static final long WORKSPACE = 41;
    private static final long PRACTICE = 3;
    private static final ReplyShape ENTRY_SHAPE =
            new ReplyShape(ReplyShape.Path.GUIDANCE_ENTRY, ReplyShape.Rule.WRONG_TYPE);
    private static final Instant SEALED = Instant.parse("2026-12-03T09:00:00Z");

    private final SealedReviewReads reads = mock(SealedReviewReads.class);
    private final TeamFeedbackPort feedback = mock(TeamFeedbackPort.class);
    private final TeamPlacePosts posts = mock(TeamPlacePosts.class);
    private final TeamDecisionReads decisions = mock(TeamDecisionReads.class);
    private final TeamGuidanceReads guidance = mock(TeamGuidanceReads.class);
    private final FeedbackModeQuery feedbackModes = mock(FeedbackModeQuery.class);
    private final StoppedPractices stoppedPractices = mock(StoppedPractices.class);
    private final Results holds = mock(Results.class);
    private final TeamGuidanceWrites writer = mock(TeamGuidanceWrites.class);
    private final TeamRedactionLock redaction = mock(TeamRedactionLock.class);
    private final TeamSealCommit commit = new TeamSealCommit(
            reads, decisions, guidance, feedbackModes, stoppedPractices, feedback, posts, holds, writer, redaction);

    private final UUID team = UUID.randomUUID();
    private final UUID review = UUID.randomUUID();
    private final UUID previous = UUID.randomUUID();
    private final UUID current = UUID.randomUUID();
    private final UUID earlier = UUID.randomUUID();
    private final Map<UUID, Results.Held> held =
            Map.of(current, new Results.Held.Stands(), earlier, new Results.Held.Stands());
    private final UUID requestId = UUID.randomUUID();
    private final MentorRequest request = mock(MentorRequest.class);
    private final MentorAttempt attempt = mock(MentorAttempt.class);

    TeamSealCommitTest() {
        when(holds.holdForTeam(eq(WORKSPACE), eq(team), any(), any(), any())).thenReturn(held);
        when(feedbackModes.effectivePlaces(anyLong(), any())).thenAnswer(call -> {
            Collection<Long> practices = call.getArgument(1);
            return practices.stream()
                    .collect(Collectors.toMap(
                            practice -> practice, practice -> FeedbackPlaces.of(FeedbackMode.AUTOMATIC)));
        });
        when(request.getId()).thenReturn(requestId);
        when(request.getReviewId()).thenReturn(review);
    }

    @Test
    void shouldRecordTheFeedbackThenThePostLast() {
        var reviewed = reviewed(requestId);
        when(posts.post(reviewed.post()))
                .thenReturn(new TeamPostResult.Written(UUID.randomUUID(), UUID.randomUUID(), 4));

        commit.committed(request, attempt, reviewed);

        var order = inOrder(feedback, posts);
        order.verify(feedback).delivered(WORKSPACE, review);
        order.verify(posts).post(reviewed.post());
    }

    /** A post that the discussion already holds is the same post: the commit stands. */
    @Test
    void shouldAcceptThePostThatTheDiscussionAlreadyHolds() {
        var reviewed = reviewed(requestId);
        when(posts.post(reviewed.post()))
                .thenReturn(new TeamPostResult.AlreadyPosted(UUID.randomUUID(), UUID.randomUUID(), 4));

        commit.committed(request, attempt, reviewed);
    }

    @Test
    void shouldTreatOtherFeedbackInTheDiscussionAsADefect() {
        var reviewed = reviewed(requestId);
        when(posts.post(reviewed.post())).thenReturn(new TeamPostResult.Conflict());

        assertThatThrownBy(() -> commit.committed(request, attempt, reviewed))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldRefuseAPostOfAnotherRequestBeforeItWritesAnything() {
        var reviewed = reviewed(UUID.randomUUID());

        assertThatThrownBy(() -> commit.committed(request, attempt, reviewed))
                .isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(feedback, posts);
    }

    /** A post without guidance changes writes no guidance and holds nothing more: the advice has nothing to say. */
    @Test
    void shouldSayNothingOfTheGuidanceWhenTheReplyChangesNone() {
        assertThat(commit.writeGuidance(reviewed(requestId))).isEqualTo(ReviewOutcome.NOTHING_TO_SAY);
        verifyNoInteractions(holds, writer, redaction);
    }

    /**
     * TEAM-GUIDANCE § 3.2: the versions and results that the writes and the post rest on are held, versions first and
     * then results, before the writer takes its own locks. A revision over the one the call read is written.
     */
    @Test
    void shouldHoldTheSourcesThenReviseOverTheRevisionThatTheCallRead() {
        UUID seen = UUID.randomUUID();
        UUID version = UUID.randomUUID();
        when(guidance.currentForTeam(WORKSPACE, team)).thenReturn(List.of(guidance(seen)));
        when(writer.priorForTeam(WORKSPACE, team, PRACTICE))
                .thenReturn(Optional.of(new TeamGuidanceWrites.Prior(UUID.randomUUID(), 4, 2, seen)));
        var sources = sources(version);
        when(writer.revise(
                        WORKSPACE,
                        team,
                        PRACTICE,
                        "Plan a fallback route.",
                        4,
                        new TeamGuidanceWrites.HeldSources(sources, held)))
                .thenReturn(new Receipt.Written(UUID.randomUUID(), UUID.randomUUID(), 5));

        var outcome = commit.writeGuidance(
                changing(new TeamGuidanceChange.Revise(PRACTICE, seen, "Plan a fallback route.", sources)));

        assertThat(outcome).isEqualTo(ReviewOutcome.WRITTEN);
        var order = inOrder(holds, redaction, writer);
        order.verify(holds).holdForTeam(WORKSPACE, team, Set.of(version), Set.of(current, earlier), List.of());
        order.verify(redaction).share(TeamRedactionLock.Taker.TEAM_GUIDANCE_WRITER);
        order.verify(writer)
                .revise(
                        WORKSPACE,
                        team,
                        PRACTICE,
                        "Plan a fallback route.",
                        4,
                        new TeamGuidanceWrites.HeldSources(sources, held));
    }

    /**
     * A retire takes its entry row and no redaction lock of its own. The seal takes the redaction lock before the
     * first entry row, so a revise of a later practice, or the post, never takes it after an entry that a practice
     * deletion waits for.
     */
    @Test
    void shouldTakeTheRedactionLockBeforeARetiresEntryRow() {
        UUID seen = UUID.randomUUID();
        when(guidance.currentForTeam(WORKSPACE, team)).thenReturn(List.of(guidance(seen, 1)));
        when(writer.priorForTeam(eq(WORKSPACE), eq(team), anyLong())).thenReturn(Optional.empty());
        var retire = TeamGuidanceWrites.RetireReason.RESOLVED;
        when(writer.retire(WORKSPACE, team, 1, retire, 0))
                .thenReturn(new Receipt.Written(UUID.randomUUID(), UUID.randomUUID(), 1));
        var sources = sources();
        when(writer.revise(
                        WORKSPACE,
                        team,
                        2,
                        "Plan a fallback route.",
                        0,
                        new TeamGuidanceWrites.HeldSources(sources, held)))
                .thenReturn(new Receipt.Written(UUID.randomUUID(), UUID.randomUUID(), 1));

        commit.writeGuidance(changing(
                new TeamGuidanceChange.Revise(2, null, "Plan a fallback route.", sources),
                new TeamGuidanceChange.Retire(1, seen, retire)));

        var order = inOrder(redaction, writer);
        order.verify(redaction).share(TeamRedactionLock.Taker.TEAM_GUIDANCE_WRITER);
        order.verify(writer).retire(WORKSPACE, team, 1, retire, 0);
        order.verify(writer)
                .revise(
                        WORKSPACE,
                        team,
                        2,
                        "Plan a fallback route.",
                        0,
                        new TeamGuidanceWrites.HeldSources(sources, held));
        verify(redaction).share(TeamRedactionLock.Taker.TEAM_GUIDANCE_WRITER);
    }

    /**
     * Changes that all failed their check write nothing, so the seal takes no redaction lock for them. One of them may
     * name no practice, and one may name a practice whose guidance stands: the writer is never called.
     */
    @Test
    void shouldTakeNoRedactionLockWhenNoChangeCanWrite() {
        when(guidance.currentForTeam(WORKSPACE, team)).thenReturn(List.of(guidance(UUID.randomUUID())));

        assertThat(commit.writeGuidance(changing(
                        new TeamGuidanceChange.Invalid(PRACTICE, TeamGuidanceChange.Invalid.Reason.SHAPE, ENTRY_SHAPE),
                        new TeamGuidanceChange.Invalid(null, TeamGuidanceChange.Invalid.Reason.SHAPE, ENTRY_SHAPE),
                        new TeamGuidanceChange.Invalid(PRACTICE, TeamGuidanceChange.Invalid.Reason.UNEARNED))))
                .isEqualTo(ReviewOutcome.TEXT_INVALID);
        verifyNoInteractions(redaction, writer);
    }

    /** Another revision became current after the call read: the seal writes nothing over it and does not try again. */
    @Test
    void shouldWriteNothingWhenAnotherRevisionIsCurrentByNow() {
        when(guidance.currentForTeam(WORKSPACE, team)).thenReturn(List.of(guidance(UUID.randomUUID())));

        var outcome = commit.writeGuidance(changing(
                new TeamGuidanceChange.Revise(PRACTICE, UUID.randomUUID(), "Plan a fallback route.", sources())));

        assertThat(outcome).isEqualTo(ReviewOutcome.VERSION_MOVED);
        verify(writer, never()).revise(anyLong(), any(), anyLong(), any(), anyLong(), any());
    }

    /** A retired entry is not current: a revise that read none renews it at the entry's version. */
    @Test
    void shouldRenewRetiredGuidanceWhenTheCallReadNone() {
        when(writer.priorForTeam(WORKSPACE, team, PRACTICE))
                .thenReturn(Optional.of(new TeamGuidanceWrites.Prior(UUID.randomUUID(), 7, 3, UUID.randomUUID())));
        var sources = sources();
        when(writer.revise(
                        WORKSPACE,
                        team,
                        PRACTICE,
                        "Plan a fallback route.",
                        7,
                        new TeamGuidanceWrites.HeldSources(sources, held)))
                .thenReturn(new Receipt.Written(UUID.randomUUID(), UUID.randomUUID(), 8));

        assertThat(commit.writeGuidance(
                        changing(new TeamGuidanceChange.Revise(PRACTICE, null, "Plan a fallback route.", sources))))
                .isEqualTo(ReviewOutcome.WRITTEN);
    }

    /**
     * A lock that the writer waits for past the pool's bound is no outcome: the exception leaves the guidance write,
     * so the commit's transaction fails as a whole, the post too, and the runner lets the lease lapse.
     */
    @Test
    void shouldFailTheCommitWhenTheWriterWaitsTooLongForALock() {
        when(writer.revise(eq(WORKSPACE), eq(team), eq(PRACTICE), any(), anyLong(), any()))
                .thenThrow(new CannotAcquireLockException("The team redaction lock is busy"));

        assertThatThrownBy(() -> commit.writeGuidance(
                        changing(new TeamGuidanceChange.Revise(PRACTICE, null, "Plan a fallback route.", sources()))))
                .isInstanceOf(CannotAcquireLockException.class);
    }

    /**
     * The strongest outcome of all changes wins: WRITTEN, OWNER_UNAVAILABLE, GATE_REFUSED, VERSION_MOVED, TEXT_INVALID,
     * then NOTHING_TO_SAY.
     */
    @Test
    void shouldRecordTheStrongestOutcomeOfTheChanges() {
        UUID seen = UUID.randomUUID();
        when(guidance.currentForTeam(WORKSPACE, team))
                .thenReturn(List.of(guidance(seen, 1), guidance(seen, 2), guidance(seen, 3)));
        when(writer.priorForTeam(eq(WORKSPACE), eq(team), anyLong()))
                .thenReturn(Optional.of(new TeamGuidanceWrites.Prior(UUID.randomUUID(), 1, 1, seen)));
        var retire = TeamGuidanceWrites.RetireReason.RESOLVED;
        when(writer.retire(WORKSPACE, team, 1, retire, 1)).thenReturn(new Receipt.Stale(2));
        when(writer.retire(WORKSPACE, team, 2, retire, 1))
                .thenReturn(new Receipt.Refused(TeamGuidanceWrites.Reason.SOURCE_UNAVAILABLE));
        when(writer.retire(WORKSPACE, team, 3, retire, 1))
                .thenReturn(new Receipt.Refused(TeamGuidanceWrites.Reason.TEAM_GONE));

        assertThat(commit.writeGuidance(
                        changing(new TeamGuidanceChange.Invalid(4L, TeamGuidanceChange.Invalid.Reason.TEXT))))
                .isEqualTo(ReviewOutcome.TEXT_INVALID);
        assertThat(commit.writeGuidance(changing(
                        new TeamGuidanceChange.Invalid(4L, TeamGuidanceChange.Invalid.Reason.TEXT),
                        new TeamGuidanceChange.Retire(1, seen, retire))))
                .isEqualTo(ReviewOutcome.VERSION_MOVED);
        assertThat(commit.writeGuidance(changing(
                        new TeamGuidanceChange.Retire(1, seen, retire),
                        new TeamGuidanceChange.Retire(2, seen, retire))))
                .isEqualTo(ReviewOutcome.GATE_REFUSED);
        assertThat(commit.writeGuidance(changing(
                        new TeamGuidanceChange.Retire(2, seen, retire),
                        new TeamGuidanceChange.Retire(3, seen, retire))))
                .isEqualTo(ReviewOutcome.OWNER_UNAVAILABLE);
    }

    /** The commit holds the reviews behind the post at its position 4: the current one and the earlier one. */
    @Test
    void shouldNameTheReviewsThatThePostRestsOn() {
        assertThat(commit.reviews(reviewed(requestId))).containsExactly(review, previous);
    }

    @Test
    void shouldHoldWhileEveryResultIsReadAsTheCallReadIt() {
        var currentRows = List.of(row(current));
        when(reads.forTeam(WORKSPACE, team, review)).thenReturn(currentRows);
        var earlierRead = new PreviousTeamReview(previous, SEALED.minusSeconds(60), List.of(row(earlier)));
        when(reads.previousForTeam(WORKSPACE, team, review)).thenReturn(Optional.of(earlierRead));

        assertThat(commit.basisCurrent(attempt, reviewed(requestId))).isTrue();
    }

    /** V40: an erasure froze a result, or a version ended, so the review reads nothing. */
    @Test
    void shouldNotHoldWhenTheReviewNoLongerReads() {
        when(reads.forTeam(WORKSPACE, team, review)).thenReturn(List.of());

        assertThat(commit.basisCurrent(attempt, reviewed(requestId))).isFalse();
    }

    /** #5617 note 3: a result that is missing from the reread counts like a frozen one. */
    @Test
    void shouldNotHoldWhenAResultIsMissingFromTheReread() {
        var replaced = List.of(row(UUID.randomUUID()));
        when(reads.forTeam(WORKSPACE, team, review)).thenReturn(replaced);
        var earlierRead = new PreviousTeamReview(previous, SEALED.minusSeconds(60), List.of(row(earlier)));
        when(reads.previousForTeam(WORKSPACE, team, review)).thenReturn(Optional.of(earlierRead));

        assertThat(commit.basisCurrent(attempt, reviewed(requestId))).isFalse();
    }

    @Test
    void shouldNotHoldWhenThePreviousReviewIsNoLongerTheOneTheCallRead() {
        var currentRows = List.of(row(current));
        when(reads.forTeam(WORKSPACE, team, review)).thenReturn(currentRows);
        when(reads.previousForTeam(WORKSPACE, team, review)).thenReturn(Optional.empty());

        assertThat(commit.basisCurrent(attempt, reviewed(requestId))).isFalse();
    }

    /** V35: a decision or guidance revision that the call read must still be current when the post commits. */
    @Test
    void shouldHoldOnlyWhileTheDecisionAndTheGuidanceThatTheCallReadAreCurrent() {
        UUID decision = UUID.randomUUID();
        UUID revision = UUID.randomUUID();
        var currentRows = List.of(row(current));
        when(reads.forTeam(WORKSPACE, team, review)).thenReturn(currentRows);
        var earlierRead = new PreviousTeamReview(previous, SEALED.minusSeconds(60), List.of(row(earlier)));
        when(reads.previousForTeam(WORKSPACE, team, review)).thenReturn(Optional.of(earlierRead));
        var reviewed = reviewed(
                requestId,
                source(4, TeamMessageSourceKind.DECISION, decision, false),
                source(5, TeamMessageSourceKind.ADVICE, revision, false));

        when(decisions.current(WORKSPACE, team, 70)).thenReturn(List.of(head(decision)));
        when(guidance.currentForTeam(WORKSPACE, team)).thenReturn(List.of(guidance(revision)));
        assertThat(commit.basisCurrent(attempt, reviewed)).as("both current").isTrue();

        when(decisions.current(WORKSPACE, team, 70)).thenReturn(List.of(head(UUID.randomUUID())));
        assertThat(commit.basisCurrent(attempt, reviewed))
                .as("the decision was superseded")
                .isFalse();

        when(decisions.current(WORKSPACE, team, 70)).thenReturn(List.of(head(decision)));
        when(guidance.currentForTeam(WORKSPACE, team)).thenReturn(List.of(guidance(UUID.randomUUID())));
        assertThat(commit.basisCurrent(attempt, reviewed))
                .as("a newer revision replaced it, or it lost its text")
                .isFalse();
    }

    /**
     * Sonnet 3: a practice that the post cites, turned to ON_REQUEST or OFF during the call, ends the attempt with a
     * changed basis, so the post never shows what a message of Hephaestus may not.
     */
    @Test
    void shouldNotHoldWhenACitedPracticeNoLongerShowsItsFeedbackUnasked() {
        var currentRows = List.of(row(current));
        when(reads.forTeam(WORKSPACE, team, review)).thenReturn(currentRows);
        var earlierRead = new PreviousTeamReview(previous, SEALED.minusSeconds(60), List.of(row(earlier)));
        when(reads.previousForTeam(WORKSPACE, team, review)).thenReturn(Optional.of(earlierRead));
        assertThat(commit.basisCurrent(attempt, reviewed(requestId)))
                .as("still shown")
                .isTrue();

        when(stoppedPractices.ofReview(WORKSPACE, review)).thenReturn(Set.of(PRACTICE));
        assertThat(commit.basisCurrent(attempt, reviewed(requestId)))
                .as("stopped and resumed since the review was asked for")
                .isFalse();
        when(stoppedPractices.ofReview(WORKSPACE, review)).thenReturn(Set.of());

        doReturn(Map.of(PRACTICE, FeedbackPlaces.of(FeedbackMode.ON_REQUEST)))
                .when(feedbackModes)
                .effectivePlaces(anyLong(), any());
        assertThat(commit.basisCurrent(attempt, reviewed(requestId)))
                .as("on request")
                .isFalse();

        doReturn(Map.of(PRACTICE, FeedbackPlaces.of(FeedbackMode.OFF)))
                .when(feedbackModes)
                .effectivePlaces(anyLong(), any());
        assertThat(commit.basisCurrent(attempt, reviewed(requestId))).as("off").isFalse();

        doReturn(Map.of(PRACTICE, FeedbackPlaces.stopped(FeedbackMode.AUTOMATIC)))
                .when(feedbackModes)
                .effectivePlaces(anyLong(), any());
        assertThat(commit.basisCurrent(attempt, reviewed(requestId)))
                .as("stopped")
                .isFalse();
    }

    /**
     * Sonnet 3, through a decision and through guidance: a practice that the post rests on only by a decision or a
     * guidance revision, turned to ON_REQUEST during the call, ends the attempt with a changed basis too.
     */
    @Test
    void shouldNotHoldWhenADecisionsOrAGuidancePracticeNoLongerShowsItsFeedbackUnasked() {
        long decided = 5;
        long advised = 6;
        UUID decision = UUID.randomUUID();
        UUID revision = UUID.randomUUID();
        var currentRows = List.of(row(current));
        when(reads.forTeam(WORKSPACE, team, review)).thenReturn(currentRows);
        var earlierRead = new PreviousTeamReview(previous, SEALED.minusSeconds(60), List.of(row(earlier)));
        when(reads.previousForTeam(WORKSPACE, team, review)).thenReturn(Optional.of(earlierRead));
        var heads = List.of(head(decision, decided));
        when(decisions.current(WORKSPACE, team, 70)).thenReturn(heads);
        var revisions = List.of(guidance(revision, advised));
        when(guidance.currentForTeam(WORKSPACE, team)).thenReturn(revisions);
        var reviewed = reviewed(
                requestId,
                source(4, TeamMessageSourceKind.DECISION, decision, false),
                source(5, TeamMessageSourceKind.ADVICE, revision, false));
        assertThat(commit.basisCurrent(attempt, reviewed))
                .as("every practice shown")
                .isTrue();

        doReturn(Map.of(
                        PRACTICE,
                        FeedbackPlaces.of(FeedbackMode.AUTOMATIC),
                        decided,
                        FeedbackPlaces.of(FeedbackMode.ON_REQUEST),
                        advised,
                        FeedbackPlaces.of(FeedbackMode.AUTOMATIC)))
                .when(feedbackModes)
                .effectivePlaces(anyLong(), any());
        assertThat(commit.basisCurrent(attempt, reviewed))
                .as("the decision's practice on request")
                .isFalse();

        doReturn(Map.of(
                        PRACTICE,
                        FeedbackPlaces.of(FeedbackMode.AUTOMATIC),
                        decided,
                        FeedbackPlaces.of(FeedbackMode.AUTOMATIC),
                        advised,
                        FeedbackPlaces.of(FeedbackMode.ON_REQUEST)))
                .when(feedbackModes)
                .effectivePlaces(anyLong(), any());
        assertThat(commit.basisCurrent(attempt, reviewed))
                .as("the guidance's practice on request")
                .isFalse();
    }

    private static TeamDecisionReads.Head head(UUID id) {
        return head(id, PRACTICE);
    }

    private static TeamDecisionReads.Head head(UUID id, long practice) {
        return new TeamDecisionReads.Head(
                id, id, practice, "key:route", UUID.randomUUID(), TeamDecisionReads.State.OPEN, "Try a route.", SEALED);
    }

    private static TeamGuidanceReads.TeamGuidanceSince guidance(UUID revision) {
        return guidance(revision, PRACTICE);
    }

    private static TeamGuidanceReads.TeamGuidanceSince guidance(UUID revision, long practice) {
        return new TeamGuidanceReads.TeamGuidanceSince(
                UUID.randomUUID(), revision, practice, "Plan routes.", SEALED, SEALED);
    }

    private Outcome.TeamReviewed changing(TeamGuidanceChange... changes) {
        var plain = reviewed(requestId);
        return new Outcome.TeamReviewed(plain.decision(), plain.post(), List.of(changes));
    }

    private TeamGuidanceWrites.Sources sources(UUID... versions) {
        var results = new ArrayList<TeamGuidanceWrites.ResultSource>();
        for (UUID version : versions) results.add(new TeamGuidanceWrites.ResultSource(current, null, version));
        if (results.isEmpty()) results.add(new TeamGuidanceWrites.ResultSource(current, null, UUID.randomUUID()));
        return new TeamGuidanceWrites.Sources(results, List.of());
    }

    private Outcome.TeamReviewed reviewed(UUID requestId, TeamPost.Source... more) {
        var sources = new ArrayList<>(List.of(
                source(0, TeamMessageSourceKind.REVIEW, review, false),
                source(1, TeamMessageSourceKind.RESULT, current, true),
                source(2, TeamMessageSourceKind.REVIEW, previous, false),
                source(3, TeamMessageSourceKind.RESULT, earlier, false)));
        sources.addAll(List.of(more));
        var post = new TeamPost(
                WORKSPACE,
                team,
                review,
                requestId,
                TeamMessageKind.REVIEW_FEEDBACK,
                new TeamPost.Composed("The route has no fallback.", null, List.of()),
                sources);
        return new Outcome.TeamReviewed(
                new ReviewDecision(ReviewOutcome.NOT_RUN, ReviewOutcome.NOTHING_TO_SAY), post, List.of());
    }

    private static TeamPost.Source source(int ordinal, TeamMessageSourceKind kind, UUID id, boolean cited) {
        return new TeamPost.Source(ordinal, kind, id, "1", SEALED, cited, null);
    }

    private static SealedTeamResult row(UUID result) {
        var snapshot = mock(AdmittedResultSnapshot.class);
        when(snapshot.id()).thenReturn(result);
        var candidate = mock(ResultCandidate.class);
        when(candidate.practiceId()).thenReturn(PRACTICE);
        when(snapshot.candidate()).thenReturn(candidate);
        return new SealedTeamResult(snapshot, null, 70, UUID.randomUUID(), SEALED, Map.of(), List.of());
    }
}
