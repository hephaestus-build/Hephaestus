package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackGate.Question;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Newest;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Problem;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWords;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWords.Words;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.StoppedFindings;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** A comment about a person or a Finding that no longer allows it is never written. */
class PointsOnWorkTest extends BaseUnitTest {
    private static final long WS = 11;
    private static final long ITEM = 22;
    private static final long AUTHOR = 33;

    private final ItemPlans plans = mock(ItemPlans.class);
    private final FindingWords words = mock(FindingWords.class);
    private final StoppedFindings stopped = mock(StoppedFindings.class);
    private final ProductItemQuery work = mock(ProductItemQuery.class);
    private final FeedbackGate gate = mock(FeedbackGate.class);
    private final Removals removals = mock(Removals.class);
    private final PointsOnWork points = new PointsOnWork(plans, words, stopped, work, gate, removals);

    private final EntryKey entry = new EntryKey(UUID.randomUUID(), Long.toString(AUTHOR), Place.WORK);
    private final Newest newest = newest(Problem.State.OPEN);
    private final Words said = new Words(entry.problem(), "The upload has no error path.", null, List.of());
    private final Question question = new Question(WS, newest.review(), ITEM, "r1", AUTHOR);

    PointsOnWorkTest() {
        lenient().when(plans.newest(eq(WS), eq(ITEM), any())).thenReturn(Map.of(entry.problem(), newest));
        lenient().when(words.of(WS, List.of(newest.version()))).thenReturn(Map.of(newest.version(), said));
        lenient().when(gate.hold(question)).thenReturn(true);
        lenient().when(work.readableByAi(WS, Set.of(ITEM))).thenReturn(Set.of(ITEM));
    }

    @Test
    void shouldHoldThePersonBeforeTheSettingsAndAllowThePoint() {
        var held = points.hold(WS, ITEM, List.of(entry));

        assertThat(held.refused()).isEmpty();
        assertThat(held.allowed()).containsExactly(Map.entry(entry, new PointsOnWork.Point(newest, said)));
        var order = inOrder(removals, gate);
        order.verify(removals).holdAccountsBeforeAdmission(new TreeSet<>(List.of(AUTHOR)));
        order.verify(gate).hold(question);
        order.verify(gate).refusal(question);
    }

    @Test
    void shouldAskOnceForThePointsOfOneReviewForOnePerson() {
        var other = new EntryKey(UUID.randomUUID(), Long.toString(AUTHOR), Place.WORK);
        var second = new Newest(UUID.randomUUID(), newest.review(), Instant.EPOCH, "r1", "MINOR", Problem.State.OPEN);
        when(plans.newest(eq(WS), eq(ITEM), any()))
                .thenReturn(Map.of(entry.problem(), newest, other.problem(), second));
        when(words.of(eq(WS), any())).thenReturn(Map.of(newest.version(), said, second.version(), said));

        assertThat(points.read(WS, ITEM, List.of(entry, other)).allowed()).containsOnlyKeys(entry, other);

        verify(gate).refusal(question);
    }

    @Test
    void shouldExplainAnUnverifiableVersionWithoutClaimingThatItChanged() {
        when(gate.refusal(question)).thenReturn(FeedbackStopReason.UNCORROBORATED);
        assertThat(points.hold(WS, ITEM, List.of(entry)).refused())
                .containsExactly(Map.entry(entry, "Hephaestus could not check whether this version is still current"));
    }

    /** The session learns no private cause: every reason about the person reads the same. */
    @ParameterizedTest
    @EnumSource(
            value = FeedbackStopReason.class,
            names = {"PERSON_SUPPRESSED", "RECIPIENT_UNAVAILABLE", "NO_AI", "DELIVERY_OFF", "OUTSIDE_CURRENT_SCOPE"})
    void shouldRefuseAPointAboutAPersonWhoMayGetNoFeedbackWithoutNamingTheCause(FeedbackStopReason reason) {
        when(gate.refusal(question)).thenReturn(reason);

        var held = points.hold(WS, ITEM, List.of(entry));

        assertThat(held.allowed()).isEmpty();
        assertThat(held.refused()).containsExactly(Map.entry(entry, "it may not be written on the work now"));
    }

    @ParameterizedTest
    @EnumSource(value = Problem.State.class, names = "OPEN", mode = EnumSource.Mode.EXCLUDE)
    void shouldRefuseAFindingThatNoLongerHolds(Problem.State state) {
        when(plans.newest(eq(WS), eq(ITEM), any())).thenReturn(Map.of(entry.problem(), newest(state)));
        assertThat(points.read(WS, ITEM, List.of(entry)).refused())
                .containsExactly(Map.entry(entry, "the newest review did not find it any more"));
    }

    /** The plan can know a Finding whose words an erasure hides or removed. */
    @Test
    void shouldRefuseAFindingWithoutWordsOrThatIsGone() {
        when(words.of(eq(WS), any())).thenReturn(Map.of());
        assertThat(points.read(WS, ITEM, List.of(entry)).refused())
                .containsExactly(Map.entry(entry, "the words of the review are gone"));

        when(plans.newest(eq(WS), eq(ITEM), any())).thenReturn(Map.of());
        assertThat(points.read(WS, ITEM, List.of(entry)).refused())
                .containsExactly(Map.entry(entry, "the words of the review are gone"));
    }

    /** An admin who turns a Workflow off wants none of its comments, also not one that a session is writing now. */
    @Test
    void shouldRefuseAFindingOfAWorkflowThatIsOff() {
        when(stopped.among(WS, List.of(newest.version()))).thenReturn(Set.of(newest.version()));
        for (var refused : List.of(points.read(WS, ITEM, List.of(entry)), points.hold(WS, ITEM, List.of(entry)))) {
            assertThat(refused.allowed()).isEmpty();
            assertThat(refused.refused()).containsExactly(Map.entry(entry, "it may not be written on the work now"));
        }
    }

    /** The author allows it, but somebody else wrote a part of the change. The session does not learn who or why. */
    @Test
    void shouldRefuseAFindingOnWorkThatAnotherContributorKeepsFromAi() {
        when(work.readableByAi(WS, Set.of(ITEM))).thenReturn(Set.of());
        for (var refused : List.of(points.read(WS, ITEM, List.of(entry)), points.hold(WS, ITEM, List.of(entry)))) {
            assertThat(refused.allowed()).isEmpty();
            assertThat(refused.refused()).containsExactly(Map.entry(entry, "it may not be written on the work now"));
        }
    }

    @Test
    void shouldDecideNothingWhileThePersonOrTheWorkspaceChanges() {
        when(gate.hold(question)).thenReturn(false);

        assertThatThrownBy(() -> points.hold(WS, ITEM, List.of(entry))).isInstanceOf(IllegalStateException.class);
    }

    private static Newest newest(Problem.State state) {
        return new Newest(UUID.randomUUID(), UUID.randomUUID(), Instant.EPOCH, "r1", "MAJOR", state);
    }
}
