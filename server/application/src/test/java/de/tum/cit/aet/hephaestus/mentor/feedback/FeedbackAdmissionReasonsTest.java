package de.tum.cit.aet.hephaestus.mentor.feedback;

import static de.tum.cit.aet.hephaestus.reviews.result.ResultTestFixtures.resultBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackCompositionContextService;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.FeedbackPreparationService;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageFeedbackRouter;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.PracticePageSupportReader;
import de.tum.cit.aet.hephaestus.mentor.feedback.delivery.RepeatedSummaryCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationDecision;
import de.tum.cit.aet.hephaestus.mentor.spi.ConversationReadinessQuery;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheck;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckFacts;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackCheckStage;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageDecision;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeLevel;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.AnsweredProblems;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.PinnedPractice;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewContextResults;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewMethod;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshot;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewSnapshotQuery;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class FeedbackAdmissionReasonsTest {
    private final Instant now = Instant.parse("2026-10-14T00:00:00Z");
    private final Clock clock = Clock.fixed(now, ZoneOffset.UTC);
    private final UUID reviewId = UUID.randomUUID();
    private final ReviewSnapshot snapshot = new ReviewSnapshot(
            reviewId,
            1,
            new ItemRef(1, 3, new ItemKind("scm.pull_request"), 42L, null, null),
            ReviewKind.ITEM,
            null,
            ReviewOrigin.EVENT,
            0,
            List.of(new PinnedPractice(
                    5,
                    8,
                    DefinitionTestFixtures.definition(),
                    "v6:" + "a".repeat(64),
                    new ReviewMethod(6, "a".repeat(64), List.of()),
                    PracticeLevel.ITEM)));
    private final Result current = Result.builder()
            .id(UUID.randomUUID())
            .workspaceId(1)
            .reviewId(reviewId)
            .practiceId(5)
            .practiceVersionId(8L)
            .itemId(3)
            .developerId(7L)
            .outcome(ResultOutcome.NOT_MET)
            .evidenceVersion((short) 1)
            .summary("Add a focused test.")
            .recordedAt(now.minusSeconds(60))
            .build();
    private final ReviewSnapshotQuery reviews = mock(ReviewSnapshotQuery.class);
    private final ResultRepository results = mock(ResultRepository.class);
    private final PracticeRepository practices = mock(PracticeRepository.class);
    private final PracticeVersionRepository versions = mock(PracticeVersionRepository.class);
    private final FeedbackQueryRepository queries = mock(FeedbackQueryRepository.class);
    private final FeedbackGate gate = mock(FeedbackGate.class);
    private final ItemDescriptorRegistry catalog = mock(ItemDescriptorRegistry.class);
    private final FeedbackBasisRepository basis = mock(FeedbackBasisRepository.class);
    private final PreviousPracticePageFeedback previous = mock(PreviousPracticePageFeedback.class);
    private final ReviewContextResults readContext = mock(ReviewContextResults.class);
    private final PracticePageSupportReader support =
            new PracticePageSupportReader(previous, practices, queries, readContext);
    private final FeedbackCompositionContextService composition = new FeedbackCompositionContextService(
            reviews,
            results,
            practices,
            versions,
            support,
            new PracticePageFeedbackRouter(),
            gate,
            mock(ResultHistoryQuery.class),
            mock(ConversationReadinessQuery.class),
            mock(AnsweredProblems.class),
            mock(ProductItemQuery.class),
            clock);
    private final FeedbackPreparationService preparation = new FeedbackPreparationService(
            reviews,
            results,
            basis,
            catalog,
            clock,
            versions,
            mock(RepeatedSummaryCheck.class),
            mock(FeedbackSupersession.class),
            support,
            composition);

    @BeforeEach
    void setup() {
        when(readContext.readAsContext(anyLong(), any(), any())).thenAnswer(call -> call.getArgument(2));
        when(reviews.find(1, reviewId)).thenReturn(Optional.of(snapshot));
        when(queries.reviewOrigins(1, List.of(reviewId))).thenReturn(List.of(ReviewOrigin.EVENT));
        when(gate.mode(current)).thenReturn(FeedbackMode.AUTOMATIC);
        when(versions.findByIdAndWorkspaceId(8L, 1L))
                .thenReturn(Optional.of(TestEntities.practiceVersion(
                        8,
                        1,
                        new JsonMapper().valueToTree(DefinitionTestFixtures.definition()),
                        "v6:" + "a".repeat(64))));
        when(results.findByWorkspaceIdAndIdIn(1, List.of(current.getId()))).thenReturn(List.of(current));
        var practice = new Practice();
        practice.setId(5L);
        practice.setWorkspace(TestEntities.workspace(1L));
        practice.setSlug("focused-tests");
        when(practices.findByIdAndWorkspaceId(5L, 1L)).thenReturn(Optional.of(practice));
        when(previous.find(1, 7, "focused-tests", now, null)).thenReturn(Optional.empty());
        when(queries.findPageSupport(anyLong(), anyLong(), anyLong(), any(), any()))
                .thenReturn(List.of(current));
        var descriptor = mock(ItemDescriptor.class);
        when(descriptor.copyCapabilities()).thenReturn(Set.of(CopyCapability.SUMMARY));
        when(catalog.descriptorFor(snapshot.item().kind())).thenReturn(Optional.of(descriptor));
    }

    @ParameterizedTest
    @CsvSource({
        "NO_AI,NO_AI",
        "PERSON_SUPPRESSED,PERSON_SUPPRESSED",
        "WORKSPACE_DELIVERY_PAUSED,WORKSPACE_DELIVERY_PAUSED",
        "EVIDENCE_NOT_PERMITTED,EVIDENCE_NOT_PERMITTED"
    })
    void retainsEachConversationRefusalThroughPreparation(FeedbackStopReason gateReason, String expected) {
        when(gate.evaluateComposition(any(), anyLong(), anyList(), any()))
                .thenReturn(new FeedbackCheck(
                        FeedbackCheckStage.COMPOSITION,
                        false,
                        gateReason,
                        now,
                        new FeedbackCheckFacts(0, 0, true, true, true, true, false, true, true, false)));
        var admission = composition.conversationDecision(snapshot, current);
        assertThat(admission.decision()).isEqualTo(ConversationDecision.GATE_REFUSED);
        assertThat(admission.stopReason()).isNotNull().hasToString(expected);
        var route = Objects.requireNonNull(
                        composition.read(1, reviewId, List.of(current.getId())).conversationEligibility())
                .results()
                .getFirst();
        assertThat(route.decision()).isEqualTo(ConversationDecision.GATE_REFUSED);
        assertThat(route.stopReason()).isNotNull().hasToString(expected);
        var prepared =
                preparation.prepare(conversationDraft(), Optional.empty()).draft();
        assertThat(prepared.state()).isEqualTo(FeedbackState.WITHHELD);
        assertThat(prepared.stopReason()).isNotNull().hasToString(expected);
    }

    @Test
    void separatesAnUnattributableSubjectFromAnUnavailableRecipient() {
        var developerless = resultBuilder(current).developerId(null).build();
        var admission = composition.conversationDecision(snapshot, developerless);
        assertThat(admission.decision()).isEqualTo(ConversationDecision.UNATTRIBUTABLE_SUBJECT);
        assertThat(admission.stopReason()).isEqualTo(FeedbackStopReason.PUBLIC_SUBJECT_INELIGIBLE);
    }

    @Test
    void rejectsNonNegativeConversationInputBeforePreparingFeedback() {
        when(results.findByWorkspaceIdAndIdIn(1, List.of(current.getId())))
                .thenReturn(List.of(
                        resultBuilder(current).outcome(ResultOutcome.MET).build()));
        assertThatThrownBy(() -> preparation.prepare(conversationDraft(), Optional.empty()))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("NOT_MET");
    }

    @Test
    void preservesPermissionRefusalWhenThePrimaryResultIsOutsideTheSupportWindow() {
        var about = resultBuilder(current)
                .recordedAt(now.minusSeconds(100 * 86400L))
                .build();
        var historical = resultBuilder(current).id(UUID.randomUUID()).itemId(4).build();
        var practice = new Practice();
        practice.setId(5L);
        practice.setWorkspace(TestEntities.workspace(1L));
        practice.setSlug("focused-tests");
        when(practices.findByIdAndWorkspaceId(5L, 1L)).thenReturn(Optional.of(practice));
        when(previous.find(1, 7, "focused-tests", now, null)).thenReturn(Optional.empty());
        when(queries.findPageSupport(anyLong(), anyLong(), anyLong(), any(), any()))
                .thenReturn(List.of(historical));
        when(gate.evaluateComposition(any(), anyLong(), anyList(), any())).thenAnswer(call -> {
            List<Result> rows = call.getArgument(2);
            boolean allowed = rows.equals(List.of(about));
            return new FeedbackCheck(
                    FeedbackCheckStage.COMPOSITION,
                    allowed,
                    allowed ? null : FeedbackStopReason.EVIDENCE_NOT_PERMITTED,
                    now,
                    new FeedbackCheckFacts(0, 0, true, allowed, true, true, false, true, true, false));
        });
        var selected = support.select(1, 7, 5, about.getReviewId(), now, null);
        assertThat(selected.evidence()).containsExactly(historical);
        var admission = composition.pageDecision(about, selected.evidence(), selected, now);
        assertThat(admission.decision()).isEqualTo(PracticePageDecision.GATE_REFUSED);
        assertThat(admission.stopReason()).isEqualTo(FeedbackStopReason.EVIDENCE_NOT_PERMITTED);
    }

    @Test
    void refusesToInventBackfillOriginForMissingReviewAuthority() {
        when(reviews.find(1, reviewId)).thenReturn(Optional.empty());
        var selection = new PracticePageSupportReader.Selection(Optional.empty(), List.of(current));
        assertThatThrownBy(() -> composition.pageDecision(current, selection.evidence(), selection, now))
                .isInstanceOf(NoSuchElementException.class);
    }

    private FeedbackDraft conversationDraft() {
        return new FeedbackDraft(
                UUID.randomUUID(),
                1,
                reviewId,
                3L,
                7,
                FeedbackDestination.CONVERSATION,
                FeedbackState.READY,
                null,
                "Add a focused test.",
                List.of(new FeedbackBasisInput(current.getId(), null, 0)),
                List.of(),
                Map.of(),
                null,
                null);
    }
}
