package de.tum.cit.aet.hephaestus.operations.research;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.ResearchParticipationQuery.ResearchQuestion;
import de.tum.cit.aet.hephaestus.mentoring.contract.MentorFigures.BasisRow;
import de.tum.cit.aet.hephaestus.mentoring.contract.MentorFigures.DecisionRow;
import de.tum.cit.aet.hephaestus.mentoring.contract.MentorFigures.FeedbackRow;
import de.tum.cit.aet.hephaestus.mentoring.contract.MentorFigures.ResponseRow;
import de.tum.cit.aet.hephaestus.operations.research.ResearchDatasetAssembler.ReviewDisclosure;
import de.tum.cit.aet.hephaestus.operations.research.ResearchDatasetAssembler.ReviewEvent;
import de.tum.cit.aet.hephaestus.operations.research.ResearchPseudonyms.Kind;
import de.tum.cit.aet.hephaestus.operations.research.ResearchRows.ItemRow;
import de.tum.cit.aet.hephaestus.practices.contract.BundleMatch;
import de.tum.cit.aet.hephaestus.practices.contract.BundleMatch.ResearchPractice;
import de.tum.cit.aet.hephaestus.practices.contract.BundleMatch.ResearchVersion;
import de.tum.cit.aet.hephaestus.practices.contract.BundleMatch.ShippedDefinition;
import de.tum.cit.aet.hephaestus.reviews.contract.ResearchResults.ProblemRow;
import de.tum.cit.aet.hephaestus.reviews.contract.ResearchResults.ResultRow;
import de.tum.cit.aet.hephaestus.reviews.contract.Reviews.ReviewPracticeRow;
import de.tum.cit.aet.hephaestus.reviews.contract.Reviews.ReviewRow;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.YearMonth;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.groups.Tuple;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
                List.of(new ReviewEvent(review, PARTICIPANT, OUTSIDER, "MET", AT, disclosure)),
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
                assertThat(row.outcome()).isEqualTo("MET");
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
                                review, PARTICIPANT, null, "MET", Instant.parse(timestamp), ReviewDisclosure.SAFE)),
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
        assertThat(dataset.cutoff()).isEqualTo("2026-10-20");
        var file = JsonMapper.builder().build().valueToTree(dataset);
        for (var version : file.path("practiceVersions")) {
            assertThat(version.has("number")).isFalse();
        }
        assertThat(file.path("reviews").size()).isPositive();
        for (var reviewRow : file.path("reviews")) {
            assertThat(reviewRow.propertyNames())
                    .containsExactlyInAnyOrder(
                            "key", "kind", "origin", "status", "orderedDate", "completedDate", "practices");
            for (var run : reviewRow.path("practices")) {
                assertThat(run.propertyNames())
                        .containsExactlyInAnyOrder("practice", "practiceVersion", "status", "reason");
            }
        }
    }

    @Test
    void shouldSerializeOnlySafeFieldsWhenTheSnapshotContainsUnsafeReviewEvents() {
        var keys = key(1);
        var projection = ResearchDatasetAssembler.projectReviewEvents(
                List.of(
                        new ReviewEvent(review, PARTICIPANT, OUTSIDER, "MET", AT, ReviewDisclosure.SAFE),
                        new ReviewEvent(mixedReview, SECOND, OUTSIDER, "NOT_MET", AT, ReviewDisclosure.NAMES_BYSTANDER),
                        new ReviewEvent(legacyReview, PARTICIPANT, null, "MET", AT, ReviewDisclosure.PRIVATE_CHECK)),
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

    private ResearchSnapshot snapshot() {
        return snapshot(List.of(new ResponseRow(complete, null, null, AT)), "NOTHING_NEW");
    }

    /** The fixture, with these responses to the complete piece in the order the person gave them. */
    private ResearchSnapshot snapshot(List<ResponseRow> responses, String withheldReason) {
        return snapshot(responses, withheldReason, false);
    }

    private ResearchSnapshot snapshot(
            List<ResponseRow> responses, String withheldReason, boolean legacyItemVersionRecorded) {
        return new ResearchSnapshot(
                41L,
                Instant.parse("2026-10-20T06:00:00Z"),
                new ResearchQuestion("2026-10-04", "AET"),
                Map.of(PARTICIPANT, 77_001L, SECOND, 77_003L),
                ResearchRows.NONE
                        .withResults(List.of(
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
                                        0,
                                        true,
                                        legacyItemVersionRecorded,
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
                                        1,
                                        false,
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
                                        1,
                                        false,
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
                                        1,
                                        false,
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
                                        1,
                                        false,
                                        true,
                                        false,
                                        AT,
                                        null,
                                        null,
                                        null)))
                        .withProblems(List.of(new ProblemRow(legacyProblem, legacy, 0, "MAJOR")))
                        .withReviews(List.of(
                                new ReviewRow(review, "ITEM", "EVENT", "COMPLETE", AT, AT),
                                new ReviewRow(mixedReview, "ITEM", "SCHEDULE", "COMPLETE", AT, AT),
                                new ReviewRow(legacyReview, "ITEM", "BACKFILL", "COMPLETE", AT, null)))
                        .withReviewPractices(List.of(
                                new ReviewPracticeRow(review, 11L, 31L, "DONE", null),
                                new ReviewPracticeRow(mixedReview, 12L, 32L, "WITHHELD", "free text, not a code"),
                                new ReviewPracticeRow(mixedReview, 11L, 31L, "WITHHELD", "ROLE_UNAVAILABLE"),
                                new ReviewPracticeRow(legacyReview, 11L, 31L, "WITHHELD", "NO_RECORDED_RESULT")))
                        .withItems(List.of(new ItemRow(21L, "scm.pull_request"), new ItemRow(22L, "scm.pull_request")))
                        .withBundle(new BundleMatch(
                                List.of(
                                        new ResearchPractice(11L, "small-pull-requests"),
                                        new ResearchPractice(12L, "private-custom")),
                                List.of(
                                        new ResearchVersion(31L, 11L, BUNDLED_DIGEST, null),
                                        new ResearchVersion(32L, 12L, CUSTOM_DIGEST, null)),
                                Map.of(
                                        "small-pull-requests",
                                        new ShippedDefinition(BUNDLED_DIGEST, PUBLIC_CRITERIA, null))))
                        .withFeedback(List.of(
                                new FeedbackRow(
                                        complete, review, 21L, PARTICIPANT, "ON_WORK", "DELIVERED", null, AT, AT, null),
                                new FeedbackRow(
                                        partial,
                                        review,
                                        null,
                                        PARTICIPANT,
                                        "PRACTICE_PAGE",
                                        "READY",
                                        null,
                                        AT,
                                        null,
                                        complete),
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
                                        null)))
                        .withBasis(List.of(
                                new BasisRow(complete, legacy, legacyProblem, 0),
                                new BasisRow(complete, bound, null, 1),
                                new BasisRow(partial, bound, null, 0),
                                // The second half of this piece's support lies outside the window.
                                new BasisRow(partial, outsideWindow, null, 1)))
                        .withDecisions(List.of(
                                new DecisionRow(complete, "WITHDRAW", AT), new DecisionRow(complete, "RESTORE", AT)))
                        .withResponses(responses));
    }

    @Test
    void shouldNotTakeAVersionWithAPackageForTheShippedPractice() {
        var bundle = new BundleMatch(
                List.of(),
                List.of(),
                Map.of("small-pull-requests", new ShippedDefinition(BUNDLED_DIGEST, "Criteria", null)));
        assertThat(bundle.sameCriteria(new ResearchVersion(31L, 11L, BUNDLED_DIGEST, null), "small-pull-requests"))
                .isTrue();
        assertThat(bundle.sameCriteria(
                        new ResearchVersion(31L, 11L, BUNDLED_DIGEST, new BundleMatch.Workflow("small", "files")),
                        "small-pull-requests"))
                .isFalse();
    }

    @Test
    void shouldMatchTheSameFilesAndPracticeKeyOnly() {
        var shipped = new BundleMatch.Workflow("small", "files");
        var bundle = new BundleMatch(
                List.of(), List.of(), Map.of("small", new ShippedDefinition(BUNDLED_DIGEST, "Criteria", shipped)));
        assertThat(bundle.sameCriteria(
                        new ResearchVersion(31L, 11L, BUNDLED_DIGEST, new BundleMatch.Workflow("small", "files")),
                        "small"))
                .isTrue();
        assertThat(bundle.sameCriteria(
                        new ResearchVersion(31L, 11L, BUNDLED_DIGEST, new BundleMatch.Workflow("small", "changed")),
                        "small"))
                .isFalse();
        assertThat(bundle.sameCriteria(
                        new ResearchVersion(31L, 11L, BUNDLED_DIGEST, new BundleMatch.Workflow("another", "files")),
                        "small"))
                .isFalse();
        assertThat(bundle.sameCriteria(new ResearchVersion(31L, 11L, BUNDLED_DIGEST, null), "small"))
                .isFalse();
    }

    private static ResearchDatasetAssembler.Assembled assemble(ResearchPseudonyms keys, ResearchSnapshot snapshot) {
        return ResearchDatasetAssembler.assemble(
                snapshot,
                UUID.fromString("00000000-0000-4000-8000-000000000001"),
                FROM,
                TO,
                Instant.parse("2036-10-01T00:00:00Z"),
                MINIMUM,
                SOURCE,
                keys);
    }

    private ResearchDatasetAssembler.Assembled assemble(ResearchPseudonyms keys) {
        return assemble(keys, snapshot());
    }

    private static ResearchPseudonyms key(int seed) {
        byte[] bytes = new byte[32];
        Arrays.fill(bytes, (byte) seed);
        return ResearchPseudonyms.withKey(bytes);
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
    void shouldKeepTheLegacyProofLabelWhenAMigratedResultHasBothVersionIdentities() {
        var keys = key(1);
        var dataset = assemble(keys, snapshot(List.of(), "NOTHING_NEW", true)).dataset();

        assertThat(dataset.results())
                .filteredOn(result -> result.key().equals(keys.key(Kind.RESULT, legacy)))
                .singleElement()
                .satisfies(result -> {
                    assertThat(result.evidenceVersion()).isZero();
                    assertThat(result.practiceVersion()).isNotNull();
                    assertThat(result.itemVersionRecorded()).isTrue();
                    assertThat(result.proof()).isEqualTo("LEGACY_CAPTURE_CONTRACT_NOT_ESTABLISHED");
                });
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
     * A response leaves only when the answer as exported changes. A disagreement reaches the export as no resolution,
     * so it reads as no answer, or as clearing an earlier one.
     */
    @Test
    void shouldExportAResponseOnlyWhenTheAnswerChanges() {
        assertThat(responsesOf(
                        new ResponseRow(complete, null, null, AT),
                        new ResponseRow(complete, null, null, AT.plusSeconds(60))))
                .as("a Disagree that was taken back")
                .isEmpty();
        assertThat(responsesOf(
                        new ResponseRow(complete, null, "HELPFUL", AT),
                        new ResponseRow(complete, null, "HELPFUL", AT.plusSeconds(60)),
                        new ResponseRow(complete, null, "HELPFUL", AT.plusSeconds(120)),
                        new ResponseRow(complete, null, "HELPFUL", AT.plusSeconds(180))))
                .as("a rating, then a Disagree with an edited note, then its retraction")
                .extracting(ResearchDataset.Response::resolution, ResearchDataset.Response::usefulness)
                .containsExactly(tuple(null, "HELPFUL"));
        assertThat(responsesOf(
                        new ResponseRow(complete, "ADDRESSED", null, AT),
                        new ResponseRow(complete, null, null, AT.plusSeconds(60))))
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
                        new ResponseRow(complete, null, "HELPFUL", AT.plus(Duration.ofDays(1)))))
                .containsExactly(new ResearchDataset.Response(null, "HELPFUL", ResearchDatasetAssembler.day(AT)));
    }

    @Test
    void shouldExportTheSameAnswerToEachPieceOfFeedback() {
        var dataset = assemble(
                        key(1),
                        snapshot(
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
        return assemble(key(1), snapshot(List.of(rows), "NOTHING_NEW")).dataset().feedback().stream()
                .filter(f -> f.basis().size() == 2)
                .findFirst()
                .orElseThrow()
                .responses();
    }

    @Test
    void shouldExportOnlyRecordedCodes() {
        assertThat(assemble(key(1)).dataset().reviews().stream().flatMap(reviewRow -> reviewRow.practices().stream()))
                .extracting(ResearchDataset.ReviewPractice::reason)
                .containsExactlyInAnyOrder(null, "UNLISTED_CODE", "ROLE_UNAVAILABLE", "NO_RECORDED_RESULT");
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
        var current = snapshot();
        var olderBundle = new ResearchSnapshot(
                current.workspaceId(),
                current.cutoff(),
                current.question(),
                current.grants(),
                current.rows()
                        .withBundle(new BundleMatch(
                                current.rows().bundle().practices(),
                                current.rows().bundle().versions(),
                                Map.of(
                                        "small-pull-requests",
                                        new ShippedDefinition("v6:" + "d".repeat(64), PUBLIC_CRITERIA, null)))));
        var drifted = ResearchDatasetAssembler.assemble(
                olderBundle,
                UUID.randomUUID(),
                FROM,
                TO,
                Instant.parse("2036-10-01T00:00:00Z"),
                MINIMUM,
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
