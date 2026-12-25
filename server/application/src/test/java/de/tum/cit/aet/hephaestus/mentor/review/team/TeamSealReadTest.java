package de.tum.cit.aet.hephaestus.mentor.review.team;

import static de.tum.cit.aet.hephaestus.mentor.review.team.TeamPacketFixtures.result;
import static de.tum.cit.aet.hephaestus.practices.PracticeContractFixtures.version;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamChoicePoints;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorTeamAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.ReviewOutcome;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamAttemptLease;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamReadHold;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamDecisionReads;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceReads;
import de.tum.cit.aet.hephaestus.mentor.spi.TeamGuidanceReads.TeamGuidanceSince;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads;
import de.tum.cit.aet.hephaestus.reviews.spi.SealedReviewReads.PreviousTeamReview;
import de.tum.cit.aet.hephaestus.reviews.spi.StoppedPractices;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackPlaces;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * What a seal post may show (MENTOR-C 12-08): only practices whose feedback may appear in a message that Hephaestus
 * starts. An {@code ON_REQUEST} or {@code OFF} practice, or one without a mode, contributes nothing.
 */
@Tag("unit")
class TeamSealReadTest {
    private static final Instant AT = Instant.parse("2026-12-01T09:00:00Z");
    private static final long SHOWN = 1;
    private static final long ON_REQUEST = 2;
    private static final long OFF = 3;
    private static final long UNKNOWN = 4;
    private static final long STOPPED = 5;
    private static final Map<Long, FeedbackPlaces> PLACES = Map.of(
            SHOWN, FeedbackPlaces.of(FeedbackMode.AUTOMATIC),
            ON_REQUEST, FeedbackPlaces.of(FeedbackMode.ON_REQUEST),
            OFF, FeedbackPlaces.of(FeedbackMode.OFF),
            STOPPED, FeedbackPlaces.stopped(FeedbackMode.AUTOMATIC));

    private final UUID version = UUID.randomUUID();

    @Test
    void shouldKeepOnlyThePracticesWhoseFeedbackAMessageOfHephaestusMayShow() {
        var shown = result(SHOWN, ResultOutcome.NOT_MET, "The route has no fallback", version, AT);
        var onRequest = result(ON_REQUEST, ResultOutcome.NOT_MET, "The labels are unclear", version, AT);
        var off = result(OFF, ResultOutcome.MET, "The scope is clear", version, AT);
        var unknown = result(UNKNOWN, ResultOutcome.MET, "The map is complete", version, AT);
        var stopped = result(STOPPED, ResultOutcome.NOT_MET, "The tests are missing", version, AT);
        var earlierShown = result(SHOWN, ResultOutcome.NOT_MET, "The route is unclear", UUID.randomUUID(), AT);
        var earlierOnRequest = result(ON_REQUEST, ResultOutcome.NOT_MET, "The labels", UUID.randomUUID(), AT);
        var read = new TeamSealRead.Postable(
                List.of(shown, onRequest, off, unknown, stopped),
                new PreviousTeamReview(UUID.randomUUID(), AT, List.of(earlierShown, earlierOnRequest)),
                List.of(decision(SHOWN), decision(ON_REQUEST), decision(STOPPED)),
                List.of(guidance(SHOWN), guidance(ON_REQUEST), guidance(OFF), guidance(STOPPED)));

        var postable = TeamSealRead.postable(read, PLACES, Set.of());

        assertThat(postable.results()).containsExactly(shown);
        assertThat(Objects.requireNonNull(postable.previous()).results()).containsExactly(earlierShown);
        assertThat(postable.decisions())
                .extracting(TeamDecisionReads.Head::practiceId)
                .containsExactly(SHOWN);
        assertThat(postable.guidance())
                .extracting(TeamGuidanceSince::practiceId)
                .containsExactly(SHOWN);
    }

    /** The resume opens the places of the practice again, but not for the review that was asked for before the stop. */
    @Test
    void shouldPostNothingOfAPracticeThatWasStoppedAndResumedSinceTheReviewWasAskedFor() {
        var shown = result(SHOWN, ResultOutcome.NOT_MET, "The route is unclear", version, AT);
        var read = new TeamSealRead.Postable(List.of(shown), null, List.of(decision(SHOWN)), List.of(guidance(SHOWN)));

        assertThat(TeamSealRead.postable(read, PLACES, Set.of()).results()).containsExactly(shown);
        var postable = TeamSealRead.postable(read, PLACES, Set.of(SHOWN));

        assertThat(postable.results()).isEmpty();
        assertThat(postable.decisions()).isEmpty();
        assertThat(postable.guidance()).isEmpty();
    }

    /**
     * The read asks which practices were stopped since the review was asked for. The places are open in both reads, as
     * they are after a resume, so only that answer keeps the post back.
     */
    @Test
    void shouldStaySilentWhenThePracticeWasStoppedAndResumedSinceTheReviewWasAskedFor() {
        var attempts = mock(MentorTeamAttempts.class);
        var reads = mock(SealedReviewReads.class);
        var feedbackModes = mock(FeedbackModeQuery.class);
        var stoppedPractices = mock(StoppedPractices.class);
        var practices = mock(PracticeVersions.class);
        var team = new ReviewScope.Team(41, UUID.randomUUID());
        var review = new SealedReviewRef(41, UUID.randomUUID(), UUID.randomUUID(), "admission");
        var lease = new TeamAttemptLease(
                team,
                UUID.randomUUID(),
                UUID.randomUUID(),
                1,
                MentorAttempt.WorkClass.BACKGROUND,
                1,
                UUID.randomUUID(),
                AT.plusSeconds(300));
        when(attempts.sealedOf(lease)).thenReturn(Optional.of(review));
        when(attempts.holdForRead(lease, List.of(review.reviewId()))).thenReturn(new TeamReadHold.Held(List.of(7L)));
        when(attempts.recordBasis(eq(lease), anyList())).thenReturn(true);
        when(reads.sealedAt(41, team.teamId(), review.reviewId())).thenReturn(Optional.of(AT));
        when(reads.forTeam(41, team.teamId(), review.reviewId()))
                .thenReturn(List.of(result(SHOWN, ResultOutcome.NOT_MET, "The route has no fallback", version, AT)));
        when(practices.versions(41, Set.of(SHOWN + 100)))
                .thenReturn(Map.of(SHOWN + 100, version(SHOWN + 100, 1, "Plan a fallback", null)));
        when(feedbackModes.effectivePlaces(41, List.of(SHOWN))).thenReturn(PLACES);
        when(stoppedPractices.ofReview(41, review.reviewId()))
                .thenReturn(Set.of())
                .thenReturn(Set.of(SHOWN));
        var read = new TeamSealRead(
                attempts,
                reads,
                mock(TeamDecisionReads.class),
                mock(TeamGuidanceReads.class),
                feedbackModes,
                stoppedPractices,
                practices,
                mock(TeamChoicePoints.class),
                mock(AccountSummaryQuery.class),
                mock(AccountIdentityQuery.class),
                mock(GitProviderRegistry.class),
                new ObjectMapper());

        assertThat(read.read(lease))
                .isInstanceOfSatisfying(
                        TeamSealRead.Packet.class,
                        packet -> assertThat(packet.ready().payload()).contains("Plan a fallback"));
        assertThat(read.read(lease)).isEqualTo(new TeamSealRead.Silent(ReviewOutcome.NOT_ENABLED));
    }

    /** Each review keeps the name it was made with; a version from before names gives the practice's slug. */
    @Test
    void shouldNameThePracticesOfBothReviewsWithOneRead() {
        var practices = mock(PracticeVersions.class);
        var now = result(SHOWN, ResultOutcome.MET, "a", version, AT);
        var before = result(OFF, ResultOutcome.MET, "b", UUID.randomUUID(), AT);
        var unnamed = new VersionFacts(OFF + 100, OFF, "clear-labels", 1, null, "v6:0", null, null, null, Map.of());
        when(practices.versions(41, Set.of(SHOWN + 100, OFF + 100)))
                .thenReturn(Map.of(SHOWN + 100, version(SHOWN + 100, 2, "Plan a fallback", null), OFF + 100, unnamed));

        var names = TeamSealRead.practiceNames(
                practices, 41, List.of(now), new PreviousTeamReview(UUID.randomUUID(), AT, List.of(before)));

        assertThat(names)
                .containsExactlyInAnyOrderEntriesOf(Map.of(SHOWN + 100, "Plan a fallback", OFF + 100, "clear-labels"));
    }

    /** A seal whose results are all of an ON_REQUEST practice has nothing to post, so the post stays silent. */
    @Test
    void shouldPostNothingFromASealWhoseResultsAreOnlyOfAnOnRequestPractice() {
        var onRequest = result(ON_REQUEST, ResultOutcome.NOT_MET, "The labels are unclear", version, AT);
        var earlier = result(ON_REQUEST, ResultOutcome.NOT_MET, "The labels", UUID.randomUUID(), AT);
        var read = new TeamSealRead.Postable(
                List.of(onRequest),
                new PreviousTeamReview(UUID.randomUUID(), AT, List.of(earlier)),
                List.of(decision(ON_REQUEST)),
                List.of(guidance(ON_REQUEST)));

        var postable = TeamSealRead.postable(read, PLACES, Set.of());

        assertThat(postable.results()).isEmpty();
        assertThat(postable.previous()).isNull();
        assertThat(postable.decisions()).isEmpty();
        assertThat(postable.guidance()).isEmpty();
    }

    @Test
    void shouldNameEveryPracticeThatTheReadFound() {
        var read = new TeamSealRead.Postable(
                List.of(result(SHOWN, ResultOutcome.MET, "a", version, AT)),
                new PreviousTeamReview(
                        UUID.randomUUID(), AT, List.of(result(OFF, ResultOutcome.MET, "b", version, AT))),
                List.of(decision(ON_REQUEST)),
                List.of(guidance(UNKNOWN)));

        assertThat(read.practiceIds()).containsExactlyInAnyOrder(SHOWN, OFF, ON_REQUEST, UNKNOWN);
    }

    /**
     * Sonnet 2: a member's provider login is a name too, so a reply that uses it is refused. The names come from two
     * reads, whatever the team's size: the accounts, then every member's links at once.
     */
    @Test
    void shouldRefuseAReplyThatNamesAMemberByTheirLogin() {
        var accounts = mock(AccountSummaryQuery.class);
        var identities = mock(AccountIdentityQuery.class);
        var providers = mock(GitProviderRegistry.class);
        var members = List.of(7L, 8L);
        when(accounts.findAllByIds(members))
                .thenReturn(Map.of(
                        7L, new AccountSummaryQuery.AccountSummary(7, "Alice Smith", null),
                        8L, new AccountSummaryQuery.AccountSummary(8, "Bo", null)));
        var alice = new AccountIdentityQuery.IdentityView(70L, 2L, "4242", "");
        var bo = new AccountIdentityQuery.IdentityView(80L, 2L, "4343", "");
        when(identities.activeLinksForAccounts(members)).thenReturn(Map.of(7L, List.of(alice), 8L, List.of(bo)));
        when(providers.profiles(anyCollection()))
                .thenReturn(Map.of(
                        new GitProviderRegistry.IdentityKey(2, "4242", ""),
                        new GitProviderRegistry.IdentityProfile("asmith42", "Alice S.", null, null),
                        new GitProviderRegistry.IdentityKey(2, "4343", ""),
                        new GitProviderRegistry.IdentityProfile("bo-dev", null, null, null)));
        var read = new TeamSealRead(
                mock(MentorTeamAttempts.class),
                mock(SealedReviewReads.class),
                mock(TeamDecisionReads.class),
                mock(TeamGuidanceReads.class),
                mock(FeedbackModeQuery.class),
                mock(StoppedPractices.class),
                mock(PracticeVersions.class),
                mock(TeamChoicePoints.class),
                accounts,
                identities,
                providers,
                new ObjectMapper());

        var names = read.names(members);

        assertThat(names.displayNames()).containsExactlyInAnyOrder("Alice Smith", "Bo", "Alice S.");
        assertThat(names.logins()).containsExactlyInAnyOrder("asmith42", "bo-dev");
        verify(providers, times(1)).profiles(anyCollection());
        verify(providers, never()).accountActors(anyLong());
        var row = result(SHOWN, ResultOutcome.NOT_MET, "The route has no fallback", version, AT);
        var packet = TeamSealPacket.of(
                new ObjectMapper(),
                new TeamSealPacket.Input(
                        41,
                        UUID.randomUUID(),
                        UUID.randomUUID(),
                        AT,
                        List.of(row),
                        null,
                        List.of(),
                        Set.of(),
                        List.of(),
                        new TeamSealReply.MemberNames(Set.of(), Set.of()),
                        Map.of()));
        var reply = "{\"body\":\"asmith42's section skips the threat model.\",\"citations\":[\""
                + row.result().id() + "\"],\"choice\":null,\"revisits\":[]}";
        assertThat(TeamSealReply.check(new ObjectMapper(), reply, packet, List.of(), names))
                .isEqualTo(new TeamSealReply.Refused(TeamSealReply.Reason.MEMBER_NAME));
    }

    private static TeamDecisionReads.Head decision(long practiceId) {
        return new TeamDecisionReads.Head(
                UUID.randomUUID(),
                UUID.randomUUID(),
                practiceId,
                "key:route",
                UUID.randomUUID(),
                TeamDecisionReads.State.OPEN,
                "Try a route.",
                AT);
    }

    private static TeamGuidanceSince guidance(long practiceId) {
        return new TeamGuidanceSince(UUID.randomUUID(), UUID.randomUUID(), practiceId, "Plan routes.", AT, AT);
    }
}
