package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Checks;
import de.tum.cit.aet.hephaestus.reviews.findings.contract.AdmittedFindings;
import de.tum.cit.aet.hephaestus.reviews.findings.contract.AdmittedFindings.Said;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.runs.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** A comment about a person or a check that no longer allows it is never written. */
class PointsOnWorkTest extends BaseUnitTest {
    private static final long WS = 11;
    private static final long AUTHOR = 33;

    private final AdmittedFindings findings = mock(AdmittedFindings.class);
    private final ReviewSnapshotQuery reviews = mock(ReviewSnapshotQuery.class);
    private final CheckRepository checks = mock(CheckRepository.class);
    private final Checks stored = mock(Checks.class);
    private final FeedbackGate gate = mock(FeedbackGate.class);
    private final Removals removals = mock(Removals.class);
    private final PointsOnWork points = new PointsOnWork(findings, reviews, checks, stored, gate, removals);

    private final UUID review = UUID.randomUUID();
    private final UUID finding = UUID.randomUUID();
    private final ReviewSnapshot snapshot = mock(ReviewSnapshot.class);
    private final EntryKey entry = new EntryKey(UUID.randomUUID(), Long.toString(AUTHOR), Place.WORK);
    private final ReviewCheck check =
            ReviewCheck.builder().id(UUID.randomUUID()).practiceId(5L).build();

    PointsOnWorkTest() {
        var practice = mock(PinnedPractice.class);
        lenient().when(practice.practiceId()).thenReturn(5L);
        lenient().when(practice.definition()).thenReturn(DefinitionTestFixtures.definition());
        lenient().when(practice.name()).thenReturn("Handles errors");
        lenient().when(practice.commentAtPlace()).thenReturn(true);
        lenient().when(snapshot.practices()).thenReturn(List.of(practice));
        lenient().when(findings.newest(eq(WS), any())).thenReturn(Map.of(entry.problem(), said("AUTHOR")));
        lenient().when(reviews.find(WS, review)).thenReturn(Optional.of(snapshot));
        lenient().when(checks.findByWorkspaceIdAndIdIn(eq(WS), any())).thenReturn(List.of(check));
        lenient().when(gate.holdForWork(snapshot, AUTHOR)).thenReturn(true);
        lenient().when(stored.hold(eq(WS), any())).thenReturn(Map.of(check.getId(), new Checks.Held.Stands()));
        gateSays(null);
    }

    @Test
    void shouldHoldThePersonBeforeTheCheckAndAllowThePoint() {
        var held = points.hold(WS, List.of(entry));

        assertThat(held.refused()).isEmpty();
        assertThat(held.allowed().get(entry)).isEqualTo(new PointsOnWork.Point(said("AUTHOR"), "Handles errors", true));
        var order = inOrder(removals, gate, stored);
        order.verify(removals).holdAccountsBeforeAdmission(new TreeSet<>(List.of(AUTHOR)));
        order.verify(gate).holdForWork(snapshot, AUTHOR);
        order.verify(stored).hold(WS, List.of(check.getId()));
    }

    @Test
    void shouldExplainAnUnverifiableVersionWithoutClaimingThatItChanged() {
        gateSays(FeedbackStopReason.UNCORROBORATED);
        assertThat(points.hold(WS, List.of(entry)).refused())
                .containsExactly(Map.entry(entry, "Hephaestus could not check whether this version is still current"));
    }

    /** The session learns no private cause: every reason about the person reads the same. */
    @ParameterizedTest
    @EnumSource(
            value = FeedbackStopReason.class,
            names = {"PERSON_SUPPRESSED", "RECIPIENT_UNAVAILABLE", "NO_AI", "DELIVERY_OFF", "REACTED_DISAGREE"})
    void shouldRefuseAPointAboutAPersonWhoMayGetNoFeedbackWithoutNamingTheCause(FeedbackStopReason reason) {
        gateSays(reason);

        var held = points.hold(WS, List.of(entry));

        assertThat(held.allowed()).isEmpty();
        assertThat(held.refused()).containsExactly(Map.entry(entry, "it may not be written on the work now"));
    }

    @Test
    void shouldRefuseACheckThatWasMarkedIncorrectBeforeOrWhileItIsHeld() {
        when(stored.hold(eq(WS), any())).thenReturn(Map.of(check.getId(), new Checks.Held.MarkedIncorrect()));
        assertThat(points.hold(WS, List.of(entry)).refused())
                .containsExactly(Map.entry(entry, "the check changed or is gone"));

        when(findings.newest(eq(WS), any())).thenReturn(Map.of());
        assertThat(points.hold(WS, List.of(entry)).refused())
                .containsExactly(Map.entry(entry, "the check is gone or marked as incorrect"));
    }

    @Test
    void shouldNotNameAnotherPersonThanTheAuthorOnTheWork() {
        when(findings.newest(eq(WS), any())).thenReturn(Map.of(entry.problem(), said("REVIEWER")));

        assertThat(points.hold(WS, List.of(entry)).refused())
                .containsExactly(Map.entry(entry, "it is not about the author of the work"));
    }

    @Test
    void shouldDecideNothingWhileThePersonOrTheWorkspaceChanges() {
        when(gate.holdForWork(snapshot, AUTHOR)).thenReturn(false);

        assertThatThrownBy(() -> points.hold(WS, List.of(entry))).isInstanceOf(IllegalStateException.class);
    }

    private void gateSays(@Nullable FeedbackStopReason reason) {
        lenient()
                .when(gate.evaluateComposition(eq(snapshot), eq(AUTHOR), any(), eq(FeedbackDestination.ON_WORK)))
                .thenReturn(new FeedbackCheck(
                        FeedbackCheckStage.COMPOSITION,
                        reason == null,
                        reason,
                        Instant.EPOCH,
                        mock(FeedbackCheckFacts.class)));
    }

    private Said said(String role) {
        return new Said(
                check.getId(),
                finding,
                review,
                Instant.EPOCH,
                5,
                AUTHOR,
                role,
                true,
                "MAJOR",
                "words",
                null,
                null,
                List.of());
    }
}
