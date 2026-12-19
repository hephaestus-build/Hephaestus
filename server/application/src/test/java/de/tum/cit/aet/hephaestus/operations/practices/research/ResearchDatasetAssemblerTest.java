package de.tum.cit.aet.hephaestus.operations.practices.research;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.ResearchParticipationQuery.ResearchQuestion;
import de.tum.cit.aet.hephaestus.agentruns.integration.core.spi.UsagePricingState;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.operations.practices.research.ResearchDatasetAssembler.ReviewDisclosure;
import de.tum.cit.aet.hephaestus.operations.practices.research.ResearchDatasetAssembler.ReviewEvent;
import de.tum.cit.aet.hephaestus.operations.practices.research.ResearchPseudonyms.Kind;
import de.tum.cit.aet.hephaestus.operations.practices.research.ResearchSnapshot.BasisRow;
import de.tum.cit.aet.hephaestus.operations.practices.research.ResearchSnapshot.DecisionRow;
import de.tum.cit.aet.hephaestus.operations.practices.research.ResearchSnapshot.FeedbackRow;
import de.tum.cit.aet.hephaestus.operations.practices.research.ResearchSnapshot.ItemRow;
import de.tum.cit.aet.hephaestus.operations.practices.research.ResearchSnapshot.PracticeRow;
import de.tum.cit.aet.hephaestus.operations.practices.research.ResearchSnapshot.PracticeVersionRow;
import de.tum.cit.aet.hephaestus.operations.practices.research.ResearchSnapshot.ProblemRow;
import de.tum.cit.aet.hephaestus.operations.practices.research.ResearchSnapshot.ResponseRow;
import de.tum.cit.aet.hephaestus.operations.practices.research.ResearchSnapshot.ResultRow;
import de.tum.cit.aet.hephaestus.operations.practices.research.ResearchSnapshot.ReviewPracticeRow;
import de.tum.cit.aet.hephaestus.operations.practices.research.ResearchSnapshot.ReviewRow;
import de.tum.cit.aet.hephaestus.operations.practices.research.ResearchSnapshot.ReviewSubjectRow;
import de.tum.cit.aet.hephaestus.practices.BundledStandards;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewUsageAttempt;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewUsageSnapshot;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.lang.reflect.RecordComponent;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.groups.Tuple;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import tools.jackson.databind.json.JsonMapper;

class ResearchDatasetAssemblerTest extends BaseUnitTest {

    /** A raised minimum, so that the default cannot pass for it. */
    private static final int MINIMUM = 50;

    private static final long PARTICIPANT = 9_001L;
    private static final long SECOND = 9_003L;
    private static final long OUTSIDER = 9_002L;
    private static final Instant FROM = Instant.parse("2026-04-01T00:00:00Z");
    private static final Instant TO = Instant.parse("2026-10-01T00:00:00Z");
    private static final Instant AT = Instant.parse("2026-06-15T12:30:00Z");
    private static final YearMonth RELEASE_PERIOD = YearMonth.of(2026, 6);
    private static final String BUNDLED_DIGEST = "v6:" + "a".repeat(64);
    private static final String CUSTOM_DIGEST = "v6:" + "b".repeat(64);
    private static final String PUBLIC_CRITERIA = "Keep each pull request focused on one change.";
    private static final String PRIVATE_CRITERIA = "SENTINEL_PRIVATE_CRITERION mentions Alice Example";
    private static final ResearchDataset.StandardSource SOURCE = new ResearchDataset.StandardSource(
            ResearchDisclosureService.CATALOG_RESOURCE, "1.2.3", "RELEASE", "c".repeat(40));

    private final UUID review = UUID.randomUUID();
    private final UUID mixedReview = UUID.randomUUID();
    private final UUID legacyReview = UUID.randomUUID();
    private final UUID legacy = UUID.randomUUID();
    private final UUID bound = UUID.randomUUID();
    private final UUID incomplete = UUID.randomUUID();
    private final UUID mixed = UUID.randomUUID();
    private final UUID outsideWindow = UUID.randomUUID();
    private final UUID outsiderResult = UUID.randomUUID();
    private final UUID legacyProblem = UUID.randomUUID();
    private final UUID complete = UUID.randomUUID();
    private final UUID partial = UUID.randomUUID();
    private final UUID unsupported = UUID.randomUUID();
    private final UUID outsiderFeedback = UUID.randomUUID();
    private final UUID job = UUID.randomUUID();

    @ParameterizedTest
    @CsvSource({
        "true, true,  SAFE,                   true,  true",
        "true, false, SAFE,                   true,  false",
        "false,true,  SAFE,                   false, false",
        "false,false, SAFE,                   false, false",
        "true, true,  QUOTES_PRIVATE_MESSAGE, false, false",
        "true, true,  NAMES_BYSTANDER,        false, false",
        "true, true,  PRIVATE_CHECK,          false, false",
        "true, true,  ,                      false, false"
    })
    void shouldProjectOnlyPermittedFieldsWhenReviewEventsHaveDifferentGrants(
            boolean subjectConsented,
            boolean reviewerConsented,
            @Nullable ReviewDisclosure disclosure,
            boolean keepsRow,
            boolean keepsReviewer) {
        Map<Long, Long> grants = new HashMap<>();
        if (subjectConsented) grants.put(PARTICIPANT, 77_001L);
        if (reviewerConsented) grants.put(OUTSIDER, 77_002L);
        var keys = key(1);
        var projection = ResearchDatasetAssembler.projectReviewEvents(
                List.of(new ReviewEvent(review, PARTICIPANT, OUTSIDER, ResultOutcome.MET, AT, disclosure)),
                grants,
                RELEASE_PERIOD,
                keys);

        if (keepsRow) {
            String subjectKey = keys.key(Kind.PARTICIPANT, PARTICIPANT);
            String reviewerKey = keepsReviewer ? keys.key(Kind.PARTICIPANT, OUTSIDER) : null;
            assertThat(projection.rows()).singleElement().satisfies(row -> {
                assertThat(row.key()).isEqualTo(keys.key(Kind.REVIEW, review));
                assertThat(row.subject()).isEqualTo(subjectKey);
                assertThat(row.reviewer()).isEqualTo(reviewerKey);
                assertThat(row.outcome()).isEqualTo(ResultOutcome.MET);
                assertThat(row.period()).isEqualTo("2026-06");
            });
            assertThat(projection.participantKeys())
                    .containsExactlyInAnyOrderEntriesOf(
                            reviewerKey == null
                                    ? Map.of(PARTICIPANT, subjectKey)
                                    : Map.of(PARTICIPANT, subjectKey, OUTSIDER, reviewerKey));
        } else {
            assertThat(projection.rows()).isEmpty();
            assertThat(projection.participantKeys()).isEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource({
        "2026-05-31T23:59:59.999999999Z, 0",
        "2026-06-01T00:00:00Z,           1",
        "2026-06-30T23:59:59.999999999Z, 1",
        "2026-07-01T00:00:00Z,           0"
    })
    void shouldCoarsenReviewTimesWhenEventsFallInTheUtcReleasePeriod(String timestamp, int expectedRows) {
        var rows = ResearchDatasetAssembler.projectReviewEvents(
                        List.of(new ReviewEvent(
                                review,
                                PARTICIPANT,
                                null,
                                ResultOutcome.MET,
                                Instant.parse(timestamp),
                                ReviewDisclosure.SAFE)),
                        Map.of(PARTICIPANT, 77_001L),
                        RELEASE_PERIOD,
                        key(1))
                .rows();

        assertThat(rows).hasSize(expectedRows).allSatisfy(row -> {
            assertThat(row.period()).isEqualTo("2026-06");
            assertThat(row.reviewer()).isNull();
        });
    }

    /**
     * ADR 0125 decision 14: the file lists participants and rows, and carries no total for the whole dataset. Any new
     * top-level field fails this test, so whoever adds one decides whether it is a figure under that rule.
     */
    @Test
    void shouldCarryNoTotalsInTheFile() {
        assertThat(Arrays.stream(ResearchDataset.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly(
                        "schema",
                        "schemaVersion",
                        "datasetId",
                        "classification",
                        "purpose",
                        "research",
                        "window",
                        "cutoff",
                        "useUntil",
                        "minimumParticipants",
                        "limitations",
                        "participants",
                        "standards",
                        "practices",
                        "practiceVersions",
                        "items",
                        "reviews",
                        "results",
                        "problems",
                        "feedback");
        assertThat(assemble(key(1)).dataset().limitations())
                .contains("NO_DATASET_TOTALS", "FEEDBACK_WITHOUT_WHOLE_SUPPORT_OMITTED");
        assertThat(assemble(key(1)).dataset().minimumParticipants())
                .as("the configured minimum, not a count of this dataset")
                .isEqualTo(MINIMUM);
    }

    @Test
    void shouldOmitWholeReviewFiguresAndParticipationLabelsEvenWhenBothPeopleConsent() {
        var dataset = assemble(key(1)).dataset();
        assertThat(dataset.participants()).hasSize(2);
        var file = JsonMapper.builder().build().valueToTree(dataset);
        assertThat(file.path("reviews").size()).isPositive();
        for (var reviewRow : file.path("reviews")) {
            assertThat(reviewRow.propertyNames())
                    .containsExactlyInAnyOrder("key", "kind", "origin", "status", "orderedDate", "completedDate", "practices");
            for (var run : reviewRow.path("practices")) {
                assertThat(run.propertyNames()).containsExactlyInAnyOrder("practice", "practiceVersion", "status", "reason");
            }
        }
    }

    @Test
    void shouldSerializeOnlySafeFieldsWhenTheSnapshotContainsUnsafeReviewEvents() {
        var keys = key(1);
        var projection = ResearchDatasetAssembler.projectReviewEvents(
                List.of(
                        new ReviewEvent(review, PARTICIPANT, OUTSIDER, ResultOutcome.MET, AT, ReviewDisclosure.SAFE),
                        new ReviewEvent(
                                mixedReview,
                                SECOND,
                                OUTSIDER,
                                ResultOutcome.NOT_MET,
                                AT,
                                ReviewDisclosure.NAMES_BYSTANDER),
                        new ReviewEvent(
                                legacyReview,
                                PARTICIPANT,
                                null,
                                ResultOutcome.MET,
                                AT,
                                ReviewDisclosure.PRIVATE_CHECK)),
                Map.of(PARTICIPANT, 77_001L, SECOND, 77_003L),
                RELEASE_PERIOD,
                keys);
        var mapper = JsonMapper.builder().build();

        assertThat(projection.participantKeys()).containsOnlyKeys(PARTICIPANT);
        assertThat(mapper.readTree(mapper.writeValueAsString(projection.rows())))
                .isEqualTo(mapper.readTree(
                        """
                        [{
                          "key": "%s",
                          "subject": "%s",
                          "reviewer": null,
                          "outcome": "MET",
                          "period": "2026-06"
                        }]
                        """.formatted(keys.key(Kind.REVIEW, review), keys.key(Kind.PARTICIPANT, PARTICIPANT))));
    }

    private ResearchSnapshot snapshot(Map<UUID, ReviewUsageSnapshot> usage) {
        return snapshot(usage, List.of(new ResponseRow(complete, "DISAGREE", null, AT)), "NOTHING_NEW");
    }

    /** The fixture, with these responses to the complete piece in the order the person gave them. */
    private ResearchSnapshot snapshot(
            Map<UUID, ReviewUsageSnapshot> usage, List<ResponseRow> responses, String withheldReason) {
        return new ResearchSnapshot(
                41L,
                Instant.parse("2026-10-20T06:00:00Z"),
                new ResearchQuestion("2026-10-04", "AET"),
                Map.of(PARTICIPANT, 77_001L, SECOND, 77_003L),
                List.of(
                        // Migrated: retains its practice version and an end marker, but no capture contract.
                        new ResultRow(
                                legacy,
                                legacyReview,
                                11L,
                                31L,
                                21L,
                                PARTICIPANT,
                                "NOT_MET",
                                "MAJOR",
                                (short) 0,
                                false,
                                false,
                                AT,
                                AT.plusSeconds(60),
                                "WORK_CHANGED",
                                null),
                        new ResultRow(
                                bound,
                                review,
                                11L,
                                31L,
                                21L,
                                PARTICIPANT,
                                "MET",
                                null,
                                (short) 1,
                                true,
                                true,
                                AT,
                                null,
                                null,
                                "INCORRECT"),
                        // A current-contract number without the identities it should carry.
                        new ResultRow(
                                incomplete,
                                review,
                                12L,
                                null,
                                21L,
                                SECOND,
                                "NOT_MET",
                                "MINOR",
                                (short) 1,
                                false,
                                false,
                                AT,
                                null,
                                null,
                                null),
                        new ResultRow(
                                mixed,
                                mixedReview,
                                12L,
                                32L,
                                22L,
                                PARTICIPANT,
                                "MET",
                                null,
                                (short) 1,
                                true,
                                true,
                                AT,
                                null,
                                null,
                                null),
                        new ResultRow(
                                outsiderResult,
                                mixedReview,
                                12L,
                                32L,
                                22L,
                                OUTSIDER,
                                "NOT_MET",
                                "MINOR",
                                (short) 1,
                                true,
                                false,
                                AT,
                                null,
                                null,
                                null)),
                List.of(new ProblemRow(legacyProblem, legacy, 0, "MAJOR")),
                List.of(
                        new ReviewRow(review, "ITEM", "EVENT", "COMPLETE", AT, AT),
                        new ReviewRow(mixedReview, "SCAN", "SCHEDULE", "COMPLETE", AT, AT),
                        new ReviewRow(legacyReview, "ITEM", "BACKFILL", "COMPLETE", AT, null)),
                List.of(
                        // Two consenting subjects, every assignment judged: whole-review facts are shared, not
                        // allocated.
                        new ReviewSubjectRow(review, 2, 0, 0, Set.of(PARTICIPANT, SECOND)),
                        new ReviewSubjectRow(mixedReview, 3, 0, 0, Set.of(PARTICIPANT, OUTSIDER)),
                        new ReviewSubjectRow(legacyReview, 0, 0, 0, Set.of(PARTICIPANT))),
                List.of(
                        new ReviewPracticeRow(review, 11L, 31L, "DONE", null, 1, true, 2, 0, 2, 0, 0),
                        new ReviewPracticeRow(
                                mixedReview, 12L, 32L, "WITHHELD", "free text, not a code", 3, true, 3, 0, 3, 0, 0),
                        new ReviewPracticeRow(
                                mixedReview, 11L, 31L, "WITHHELD", "CONSENT_WITHHELD", 3, true, 3, 1, 2, 0, 0),
                        new ReviewPracticeRow(
                                legacyReview, 11L, 31L, "WITHHELD", "NO_RECORDED_RESULT", null, null, 0, 0, 0, 0, 0)),
                usage,
                List.of(new ItemRow(21L, "scm.pull_request"), new ItemRow(22L, "scm.pull_request")),
                List.of(new PracticeRow(11L, "small-pull-requests"), new PracticeRow(12L, "private-custom")),
                List.of(
                        new PracticeVersionRow(31L, 11L, 3, BUNDLED_DIGEST),
                        new PracticeVersionRow(32L, 12L, 1, CUSTOM_DIGEST)),
                List.of(
                        new FeedbackRow(complete, review, 21L, PARTICIPANT, "ON_WORK", "DELIVERED", null, AT, AT, null),
                        new FeedbackRow(
                                partial, review, null, PARTICIPANT, "PRACTICE_PAGE", "READY", null, AT, null, complete),
                        new FeedbackRow(
                                unsupported,
                                review,
                                null,
                                PARTICIPANT,
                                "PRACTICE_PAGE",
                                "WITHHELD",
                                withheldReason,
                                AT,
                                null,
                                outsideWindow),
                        new FeedbackRow(
                                outsiderFeedback,
                                mixedReview,
                                22L,
                                OUTSIDER,
                                "ON_WORK",
                                "READY",
                                null,
                                AT,
                                null,
                                null)),
                List.of(
                        new BasisRow(complete, legacy, legacyProblem, 0),
                        new BasisRow(complete, bound, null, 1),
                        new BasisRow(partial, bound, null, 0),
                        // The second half of this piece's support lies outside the window.
                        new BasisRow(partial, outsideWindow, null, 1)),
                List.of(new DecisionRow(complete, "WITHDRAW", AT), new DecisionRow(complete, "RESTORE", AT)),
                responses);
    }

    private ResearchDatasetAssembler.Assembled assemble(ResearchPseudonyms keys, Map<UUID, ReviewUsageSnapshot> usage) {
        return assemble(keys, snapshot(usage));
    }

    private static ResearchDatasetAssembler.Assembled assemble(ResearchPseudonyms keys, ResearchSnapshot snapshot) {
        return ResearchDatasetAssembler.assemble(
                snapshot,
                UUID.fromString("00000000-0000-4000-8000-000000000001"),
                FROM,
                TO,
                Instant.parse("2036-10-01T00:00:00Z"),
                MINIMUM,
                Map.of("small-pull-requests", new BundledStandards.Standard(BUNDLED_DIGEST, PUBLIC_CRITERIA)),
                SOURCE,
                keys);
    }

    private ResearchDatasetAssembler.Assembled assemble(ResearchPseudonyms keys) {
        return assemble(keys, Map.of());
    }

    private static ResearchPseudonyms key(int seed) {
        byte[] bytes = new byte[32];
        Arrays.fill(bytes, (byte) seed);
        return ResearchPseudonyms.withKey(bytes);
    }

    private static ResearchDataset.Review reviewWithScope(ResearchDataset dataset, ReviewSubjectScope scope) {
        return dataset.reviews().stream()
                .filter(r -> r.subjectScope().equals(scope.name()))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void shouldKeepLegacyResultsAndDeriveProofFromRecordedIdentitiesNotTheVersionNumber() {
        var dataset = assemble(key(1)).dataset();

        assertThat(dataset.results()).hasSize(4);
        var legacyRecord = dataset.results().stream()
                .filter(r -> r.evidenceVersion() == 0)
                .findFirst()
                .orElseThrow();
        assertThat(legacyRecord.proof()).isEqualTo("LEGACY_CAPTURE_CONTRACT_NOT_ESTABLISHED");
        assertThat(legacyRecord.practiceVersion())
                .as("a retained version is kept")
                .isNotNull();
        assertThat(legacyRecord.currentness()).isEqualTo("ENDED");
        assertThat(legacyRecord.endReason()).isEqualTo("WORK_CHANGED");
        assertThat(legacyRecord.resultCoverageRecord()).isEqualTo("NOT_RECORDED");
        assertThat(dataset.problems())
                .singleElement()
                .satisfies(p -> assertThat(p.result()).isEqualTo(legacyRecord.key()));
        assertThat(dataset.results())
                .filteredOn(r -> r.evidenceVersion() == 1)
                .extracting(ResearchDataset.Result::proof)
                .containsExactlyInAnyOrder(
                        "VERSION_IDENTITIES_RECORDED", "VERSION_IDENTITIES_INCOMPLETE", "VERSION_IDENTITIES_RECORDED");
        assertThat(dataset.limitations())
                .contains("LEGACY_RESULTS_CAPTURE_CONTRACT_NOT_ESTABLISHED", "RESULT_COVERAGE_IS_PER_RESULT_MARKER")
                .doesNotContain("MODEL_USAGE_NOT_EXPORTED");
    }

    @Test
    void shouldExportFeedbackOnlyWithItsWholeSupport() {
        var assembled = assemble(key(1));
        var dataset = assembled.dataset();

        assertThat(assembled.receiptCounts().feedbackExcluded())
                .as("the participant's piece with partial support, not the outsider's")
                .isOne();
        assertThat(dataset.feedback())
                .as("partial support and the outsider's piece are absent, not trimmed")
                .hasSize(2);
        var full = dataset.feedback().stream()
                .filter(f -> f.basis().size() == 2)
                .findFirst()
                .orElseThrow();
        assertThat(full.basis().get(0).problem()).isNotNull();
        assertThat(full.decisions())
                .extracting(ResearchDataset.Decision::action)
                .contains("WITHDRAW", "RESTORE");
        var unsupportedRecord = dataset.feedback().stream()
                .filter(f -> f.basis().isEmpty())
                .findFirst()
                .orElseThrow();
        assertThat(unsupportedRecord.replaces()).isNull();
        assertThat(unsupportedRecord.replacesNotExported()).isTrue();
    }

    /**
     * Only the person sees their disagreement, its existence included. A response leaves only when the answer as exported
     * changes, so a Disagree reads as no answer, or as clearing an earlier one.
     */
    @Test
    void shouldExportTheSameResponsesWhetherOrNotTheDeveloperDisagreed() {
        assertThat(responsesOf(
                        new ResponseRow(complete, "DISAGREE", null, AT),
                        new ResponseRow(complete, null, null, AT.plusSeconds(60))))
                .as("a Disagree that was taken back")
                .isEmpty();
        assertThat(responsesOf(
                        new ResponseRow(complete, null, "HELPFUL", AT),
                        new ResponseRow(complete, "DISAGREE", "HELPFUL", AT.plusSeconds(60)),
                        new ResponseRow(complete, "DISAGREE", "HELPFUL", AT.plusSeconds(120)),
                        new ResponseRow(complete, null, "HELPFUL", AT.plusSeconds(180))))
                .as("a rating, then a Disagree with an edited note, then its retraction")
                .extracting(ResearchDataset.Response::resolution, ResearchDataset.Response::usefulness)
                .containsExactly(tuple(null, "HELPFUL"));
        assertThat(responsesOf(
                        new ResponseRow(complete, "ADDRESSED", null, AT),
                        new ResponseRow(complete, "DISAGREE", null, AT.plusSeconds(60))))
                .as("a Disagree after an answer, and the same answer cleared")
                .isEqualTo(responsesOf(
                        new ResponseRow(complete, "ADDRESSED", null, AT),
                        new ResponseRow(complete, null, null, AT.plusSeconds(60))))
                .extracting(ResearchDataset.Response::resolution, ResearchDataset.Response::usefulness)
                .containsExactly(tuple("ADDRESSED", null), tuple(null, null));
    }

    @Test
    void shouldKeepTheDayOfAnAnswerWhenTheDeveloperDisagreesLater() {
        assertThat(responsesOf(
                        new ResponseRow(complete, null, "HELPFUL", AT),
                        new ResponseRow(complete, "DISAGREE", "HELPFUL", AT.plus(Duration.ofDays(1)))))
                .containsExactly(new ResearchDataset.Response(null, "HELPFUL", ResearchDatasetAssembler.day(AT)));
    }

    @Test
    void shouldExportTheSameAnswerToEachPieceOfFeedback() {
        var dataset = assemble(
                        key(1),
                        snapshot(
                                Map.of(),
                                List.of(
                                        new ResponseRow(complete, "ADDRESSED", null, AT),
                                        new ResponseRow(unsupported, "ADDRESSED", null, AT)),
                                "NOTHING_NEW"))
                .dataset();

        assertThat(dataset.feedback().stream().flatMap(piece -> piece.responses().stream()))
                .hasSize(2);
    }

    @Test
    void shouldKeepOtherAnswersInTheOrderTheDeveloperGaveThem() {
        assertThat(responsesOf(
                        new ResponseRow(complete, null, "UNHELPFUL", AT),
                        new ResponseRow(complete, "NOT_APPLICABLE", "HELPFUL", AT.plusSeconds(60)),
                        new ResponseRow(complete, "ADDRESSED", "HELPFUL", AT.plusSeconds(120))))
                .extracting(ResearchDataset.Response::resolution, ResearchDataset.Response::usefulness)
                .containsExactly(
                        tuple(null, "UNHELPFUL"), tuple("NOT_APPLICABLE", "HELPFUL"), tuple("ADDRESSED", "HELPFUL"));
    }

    private List<ResearchDataset.Response> responsesOf(ResponseRow... rows) {
        return assemble(key(1), snapshot(Map.of(), List.of(rows), "NOTHING_NEW")).dataset().feedback().stream()
                .filter(f -> f.basis().size() == 2)
                .findFirst()
                .orElseThrow()
                .responses();
    }

    /** What the person answered or set for themselves reads as one with reasons that no person caused. */
    @ParameterizedTest
    @EnumSource(
            value = FeedbackStopReason.class,
            names = {
                "REACTED_DISAGREE",
                "REACTED_NOT_APPLICABLE",
                "NOTHING_NEW",
                "REPEATS_DELIVERED_NOTE",
                "COMPOSER_WITHHELD",
                "NO_AI",
                "DELIVERY_OFF",
                "PERSON_SUPPRESSED",
                "RECIPIENT_UNAVAILABLE",
                "CONSENT_WITHHELD"
            })
    void shouldExportOneReasonForFeedbackThatThePersonOrNobodyHeldBack(FeedbackStopReason stored) {
        assertThat(exportedStopReason(stored.name())).isEqualTo("NOT_SENT_AGAIN");
    }

    @Test
    void shouldExportOtherStopReasonsAsStoredAndAnUnknownOneAsNone() {
        assertThat(exportedStopReason("VOLUME_CAPPED")).isEqualTo("VOLUME_CAPPED");
        assertThat(exportedStopReason("ITEM_MERGED")).isEqualTo("ITEM_MERGED");
        assertThat(exportedStopReason("A_REASON_OF_A_NEWER_RELEASE")).isNull();
    }

    private @Nullable String exportedStopReason(String stored) {
        return assemble(key(1), snapshot(Map.of(), List.of(), stored)).dataset().feedback().stream()
                .filter(f -> f.state().equals("WITHHELD"))
                .findFirst()
                .orElseThrow()
                .stopReason();
    }

    @Test
    void shouldReportWholeReviewUsageAsTheOwnerGaveItWithZeroAndNullPricingKeptApart() {
        var usage = new ReviewUsageSnapshot(
                new BigDecimal("0.0000"),
                true,
                5,
                1_000,
                400,
                List.of(
                        new ReviewUsageAttempt(
                                job,
                                0,
                                3,
                                600,
                                250,
                                90,
                                100,
                                0,
                                new BigDecimal("0.0000"),
                                UsagePricingState.NO_CHARGE,
                                false),
                        new ReviewUsageAttempt(
                                job,
                                1,
                                2,
                                400,
                                150,
                                40,
                                0,
                                10,
                                new BigDecimal("0.0000"),
                                UsagePricingState.NO_CHARGE,
                                false)));
        var dataset =
                assemble(key(1), Map.of(review, usage, mixedReview, usage)).dataset();

        var shared = reviewWithScope(dataset, ReviewSubjectScope.ALL_SUBJECTS_PARTICIPATING)
                .usage();
        assertThat(shared.state()).isEqualTo("RETAINED");
        assertThat(shared.allocation()).isEqualTo("WHOLE_REVIEW_NOT_ALLOCATED");
        assertThat(shared.measurementCoverage()).isEqualTo("NOT_RECORDED");
        assertThat(shared.priced()).isTrue();
        assertThat(shared.costUsd()).as("measured no-charge, not missing").isEqualTo("0.0000");
        assertThat(shared.outputTokens())
                .as("the owner's total; reasoning is not added again")
                .isEqualTo(400L);
        assertThat(shared.attempts())
                .extracting(ResearchDataset.UsageAttempt::attempt)
                .containsExactly(0, 1);
        assertThat(shared.attempts())
                .extracting(ResearchDataset.UsageAttempt::job)
                .doesNotContain(job.toString());

        var mixedUsage = reviewWithScope(dataset, ReviewSubjectScope.INCLUDES_NON_PARTICIPANT)
                .usage();
        assertThat(mixedUsage.state()).isEqualTo("UNAVAILABLE");
        assertThat(mixedUsage.unavailableReason()).isEqualTo("INCLUDES_NON_PARTICIPANT");
        assertThat(mixedUsage.costUsd()).isNull();
        assertThat(mixedUsage.calls()).isNull();
        assertThat(mixedUsage.attempts()).isEmpty();

        var legacyUsage = reviewWithScope(dataset, ReviewSubjectScope.ASSIGNMENTS_NOT_RECORDED)
                .usage();
        assertThat(legacyUsage.unavailableReason()).isEqualTo("ASSIGNMENTS_NOT_RECORDED");
    }

    @Test
    void shouldKeepUnpricedUsageNullAndAbsentLedgerRowsDistinctFromZero() {
        var unpriced = new ReviewUsageSnapshot(
                null,
                false,
                2,
                300,
                120,
                List.of(
                        new ReviewUsageAttempt(
                                job, 0, 1, 100, 60, 0, 0, 0, new BigDecimal("0.0100"), UsagePricingState.PRICED, false),
                        new ReviewUsageAttempt(job, 1, 1, 200, 60, 0, 0, 0, null, UsagePricingState.UNPRICED, false)));

        var priced = reviewWithScope(
                        assemble(key(1), Map.of(review, unpriced)).dataset(),
                        ReviewSubjectScope.ALL_SUBJECTS_PARTICIPATING)
                .usage();
        assertThat(priced.priced()).isFalse();
        assertThat(priced.costUsd()).isNull();
        assertThat(priced.attempts())
                .extracting(ResearchDataset.UsageAttempt::costUsd)
                .containsExactly("0.0100", null);
        assertThat(priced.attempts())
                .extracting(ResearchDataset.UsageAttempt::pricingState)
                .containsExactly("PRICED", "UNPRICED");

        var absent = reviewWithScope(assemble(key(1)).dataset(), ReviewSubjectScope.ALL_SUBJECTS_PARTICIPATING)
                .usage();
        assertThat(absent.state()).isEqualTo("NO_RETAINED_LEDGER_ROWS");
        assertThat(absent.calls()).isNull();
        assertThat(absent.priced()).isNull();
    }

    @Test
    void shouldClassifyReviewSubjectsFromAssignmentAndResultFacts() {
        Set<Long> participants = Set.of(PARTICIPANT, SECOND);

        assertThat(ReviewSubjectScope.of(new ReviewSubjectRow(review, 2, 0, 0, Set.of(PARTICIPANT)), participants))
                .isEqualTo(ReviewSubjectScope.ALL_SUBJECTS_PARTICIPATING);
        assertThat(ReviewSubjectScope.of(new ReviewSubjectRow(review, 2, 1, 0, Set.of(PARTICIPANT)), participants))
                .as("a listed but unjudged assignment may be about someone else")
                .isEqualTo(ReviewSubjectScope.ATTRIBUTION_UNKNOWN);
        assertThat(ReviewSubjectScope.of(new ReviewSubjectRow(review, 2, 0, 1, Set.of(PARTICIPANT)), participants))
                .isEqualTo(ReviewSubjectScope.ATTRIBUTION_UNKNOWN);
        assertThat(ReviewSubjectScope.of(
                        new ReviewSubjectRow(review, 2, 0, 0, Set.of(PARTICIPANT, OUTSIDER)), participants))
                .isEqualTo(ReviewSubjectScope.INCLUDES_NON_PARTICIPANT);
        assertThat(ReviewSubjectScope.of(new ReviewSubjectRow(review, 0, 0, 0, Set.of(PARTICIPANT)), participants))
                .isEqualTo(ReviewSubjectScope.ASSIGNMENTS_NOT_RECORDED);
        assertThat(ReviewSubjectScope.of(null, participants)).isEqualTo(ReviewSubjectScope.ASSIGNMENTS_NOT_RECORDED);
    }

    @Test
    void shouldWithholdWholeReviewCountsUnlessEverySubjectParticipatesAndOnlyExportRecordedCodes() {
        var dataset = assemble(key(1)).dataset();

        var shared = reviewWithScope(dataset, ReviewSubjectScope.ALL_SUBJECTS_PARTICIPATING);
        assertThat(shared.practices()).singleElement().satisfies(run -> {
            assertThat(run.status()).isEqualTo("DONE");
            assertThat(run.itemsListed()).isEqualTo(1);
            assertThat(run.assignments()).isEqualTo(new ResearchDataset.Assignments(true, 0, 2, 0, 0));
        });
        assertThat(reviewWithScope(dataset, ReviewSubjectScope.INCLUDES_NON_PARTICIPANT)
                        .practices())
                .allSatisfy(run -> {
                    assertThat(run.itemsListed()).isNull();
                    assertThat(run.assignments()).isNull();
                })
                .extracting(ResearchDataset.ReviewPractice::reason)
                .as("a setting of a person reads as a role that no eligible person holds")
                .containsExactlyInAnyOrder("UNLISTED_CODE", "ROLE_UNAVAILABLE");
        var legacyRun = reviewWithScope(dataset, ReviewSubjectScope.ASSIGNMENTS_NOT_RECORDED)
                .practices()
                .getFirst();
        assertThat(legacyRun.reason()).isEqualTo("NO_RECORDED_RESULT");
        assertThat(legacyRun.assignments()).isNull();
    }

    @Test
    void shouldIncludePublicBundledCriteriaOnlyForExactBundleMatchesAndNeverPrivateOnes() throws Exception {
        var assembled = assemble(key(1));
        var dataset = assembled.dataset();

        assertThat(dataset.standards()).singleElement().satisfies(s -> {
            assertThat(s.slug()).isEqualTo("small-pull-requests");
            assertThat(s.reviewDigest()).isEqualTo(BUNDLED_DIGEST);
            assertThat(s.criteria()).isEqualTo(PUBLIC_CRITERIA);
            assertThat(s.source()).isEqualTo(SOURCE);
        });
        assertThat(dataset.practiceVersions())
                .extracting(
                        ResearchDataset.PracticeVersion::reviewDefinition, ResearchDataset.PracticeVersion::standard)
                .containsExactlyInAnyOrder(
                        Tuple.tuple(ResearchDatasetAssembler.MATCHES_EXPORTING_BUNDLE, "small-pull-requests"),
                        Tuple.tuple(ResearchDatasetAssembler.NOT_MATCHED, null));
        String json = new String(JsonMapper.builder().build().writeValueAsBytes(dataset), StandardCharsets.UTF_8);
        assertThat(json)
                .contains(PUBLIC_CRITERIA)
                .doesNotContain(PRIVATE_CRITERIA)
                .doesNotContain(CUSTOM_DIGEST);

        // An older or edited version of a shipped practice is not presumed public.
        var drifted = ResearchDatasetAssembler.assemble(
                snapshot(Map.of()),
                UUID.randomUUID(),
                FROM,
                TO,
                Instant.parse("2036-10-01T00:00:00Z"),
                MINIMUM,
                Map.of("small-pull-requests", new BundledStandards.Standard("v6:" + "d".repeat(64), PUBLIC_CRITERIA)),
                SOURCE,
                key(1));
        assertThat(drifted.dataset().standards()).isEmpty();
        assertThat(drifted.dataset().practiceVersions())
                .extracting(ResearchDataset.PracticeVersion::reviewDefinition)
                .containsOnly(ResearchDatasetAssembler.NOT_MATCHED);
    }

    @Test
    void shouldNeverSerialiseDatabaseIdentifiersOrOutsiders() {
        var assembled = assemble(key(1));
        String json =
                new String(JsonMapper.builder().build().writeValueAsBytes(assembled.dataset()), StandardCharsets.UTF_8);

        for (Object raw : List.of(
                review,
                legacy,
                bound,
                outsideWindow,
                outsiderResult,
                legacyProblem,
                complete,
                partial,
                unsupported,
                outsiderFeedback,
                job,
                PARTICIPANT,
                OUTSIDER,
                77_001L,
                CUSTOM_DIGEST,
                "private-custom",
                "free text")) {
            assertThat(json).as("raw value %s", raw).doesNotContain(raw.toString());
        }
        assertThat(json).contains("\"classification\":\"PSEUDONYMOUS_PERSONAL_DATA\"");
        assertThat(json).contains("\"severity\":null");
        assertThat(assembled.participantKeys()).containsOnlyKeys(PARTICIPANT, SECOND);
    }

    /** One review shared by A (result in the window) and B (support outside it, or an unjudged assignment). */
    private ResearchDatasetAssembler.Assembled sharedReview(Map<Long, Long> grants, ReviewSubjectRow subjectsOfReview) {
        var snapshot = new ResearchSnapshot(
                41L,
                Instant.parse("2026-10-20T06:00:00Z"),
                new ResearchQuestion("2026-10-04", "AET"),
                grants,
                List.of(new ResultRow(
                        bound,
                        review,
                        11L,
                        31L,
                        21L,
                        PARTICIPANT,
                        "MET",
                        null,
                        (short) 1,
                        true,
                        true,
                        AT,
                        null,
                        null,
                        null)),
                List.of(),
                List.of(new ReviewRow(review, "ITEM", "EVENT", "COMPLETE", AT, AT)),
                List.of(subjectsOfReview),
                List.of(new ReviewPracticeRow(review, 11L, 31L, "DONE", null, 1, true, 2, 1, 1, 0, 0)),
                Map.of(
                        review,
                        new ReviewUsageSnapshot(
                                new BigDecimal("0.0100"),
                                true,
                                1,
                                10,
                                5,
                                List.of(new ReviewUsageAttempt(
                                        job,
                                        0,
                                        1,
                                        10,
                                        5,
                                        0,
                                        0,
                                        0,
                                        new BigDecimal("0.0100"),
                                        UsagePricingState.PRICED,
                                        false)))),
                List.of(new ItemRow(21L, "scm.pull_request")),
                List.of(new PracticeRow(11L, null)),
                List.of(new PracticeVersionRow(31L, 11L, 1, CUSTOM_DIGEST)),
                List.of(),
                List.of(),
                List.of(),
                List.of());
        return ResearchDatasetAssembler.assemble(
                snapshot,
                UUID.randomUUID(),
                FROM,
                TO,
                Instant.parse("2036-10-01T00:00:00Z"),
                MINIMUM,
                Map.of(),
                SOURCE,
                key(1));
    }

    @Test
    void shouldBindEverySubjectOfSharedReviewFactsEvenWithoutOwnRowsInTheWindow() {
        var assembled = sharedReview(
                Map.of(PARTICIPANT, 77_001L, SECOND, 77_003L),
                new ReviewSubjectRow(review, 2, 0, 0, Set.of(PARTICIPANT, SECOND)));
        var dataset = assembled.dataset();

        assertThat(dataset.results()).as("only A has a row in the window").hasSize(1);
        assertThat(assembled.participantKeys())
                .as("B is in the protected mapping and the final grant check")
                .containsOnlyKeys(PARTICIPANT, SECOND);
        assertThat(dataset.participants()).hasSize(2);
        assertThat(dataset.reviews()).singleElement().satisfies(r -> {
            assertThat(r.subjectScope()).isEqualTo("ALL_SUBJECTS_PARTICIPATING");
            assertThat(r.subjectParticipants())
                    .containsExactlyInAnyOrder(
                            assembled.participantKeys().get(PARTICIPANT),
                            assembled.participantKeys().get(SECOND));
            assertThat(r.usage().state()).isEqualTo("RETAINED");
            assertThat(r.usage().allocation()).isEqualTo("WHOLE_REVIEW_NOT_ALLOCATED");
        });
    }

    @Test
    void shouldExposeNoOtherKeyAndNoSharedFactWhenASubjectIsNotAuthorisedOrUnknown() {
        var nonParticipant = sharedReview(
                Map.of(PARTICIPANT, 77_001L), new ReviewSubjectRow(review, 2, 0, 0, Set.of(PARTICIPANT, SECOND)));
        assertThat(nonParticipant.participantKeys()).containsOnlyKeys(PARTICIPANT);
        assertThat(nonParticipant.dataset().reviews()).singleElement().satisfies(r -> {
            assertThat(r.subjectScope()).isEqualTo("INCLUDES_NON_PARTICIPANT");
            assertThat(r.subjectParticipants()).isEmpty();
            assertThat(r.usage().calls()).isNull();
            assertThat(r.practices().getFirst().assignments()).isNull();
        });

        // An unjudged assignment with no usable recorded developer: unknown, never filled in.
        var unknown = sharedReview(
                Map.of(PARTICIPANT, 77_001L, SECOND, 77_003L),
                new ReviewSubjectRow(review, 2, 1, 0, Set.of(PARTICIPANT)));
        assertThat(unknown.participantKeys()).containsOnlyKeys(PARTICIPANT);
        assertThat(unknown.dataset().reviews()).singleElement().satisfies(r -> {
            assertThat(r.subjectScope()).isEqualTo("ATTRIBUTION_UNKNOWN");
            assertThat(r.subjectParticipants()).isEmpty();
            assertThat(r.usage().state()).isEqualTo("UNAVAILABLE");
        });
    }

    /**
     * B is no participant and gets no key, so a withdrawal by B after the release can owe no removal. The label must
     * therefore read the same with and without a grant of B.
     */
    @ParameterizedTest
    @CsvSource({"0, 0, 0, ASSIGNMENTS_NOT_RECORDED", "2, 1, 0, ATTRIBUTION_UNKNOWN", "2, 0, 1, ATTRIBUTION_UNKNOWN"})
    void shouldLabelAReviewOfUnknownPeopleWithoutRelyingOnAnybodysGrant(
            int assignments, int unattributedAssignments, int unattributedResults, ReviewSubjectScope scope) {
        for (Map<Long, Long> grants :
                List.of(Map.of(PARTICIPANT, 77_001L, SECOND, 77_003L), Map.of(PARTICIPANT, 77_001L))) {
            var assembled = sharedReview(
                    grants,
                    new ReviewSubjectRow(
                            review,
                            assignments,
                            unattributedAssignments,
                            unattributedResults,
                            Set.of(PARTICIPANT, SECOND)));

            assertThat(assembled.dataset().reviews()).singleElement().satisfies(r -> {
                assertThat(r.subjectScope()).isEqualTo(scope.name());
                assertThat(r.usage().unavailableReason()).isEqualTo(scope.name());
                assertThat(r.practices().getFirst().assignments()).isNull();
            });
            assertThat(assembled.participantKeys()).containsOnlyKeys(PARTICIPANT);
        }
    }

    @Test
    void shouldDeriveKeysPerExportAndPerRecordKind() {
        var first = assemble(key(1));
        var second = assemble(key(2));
        String participant = first.participantKeys().get(PARTICIPANT);

        assertThat(participant).matches("^p_[a-z2-7]{26}$");
        assertThat(assemble(key(1)).participantKeys()).containsEntry(PARTICIPANT, participant);
        assertThat(second.participantKeys().get(PARTICIPANT)).isNotEqualTo(participant);
        var keys = key(3);
        assertThat(keys.key(ResearchPseudonyms.Kind.PRACTICE, 11L).substring(2))
                .as("the same id in two domains gets unrelated keys")
                .isNotEqualTo(keys.key(ResearchPseudonyms.Kind.ITEM, 11L).substring(2));
    }
}
