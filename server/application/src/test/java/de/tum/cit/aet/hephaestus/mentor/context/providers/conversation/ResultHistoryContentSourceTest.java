package de.tum.cit.aet.hephaestus.mentor.context.providers.conversation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.agentruns.context.HistoryCopies;
import de.tum.cit.aet.hephaestus.mentor.spi.ProblemAnswers;
import de.tum.cit.aet.hephaestus.reviews.result.PracticeAssessments;
import de.tum.cit.aet.hephaestus.reviews.result.TeamObservationReads;
import de.tum.cit.aet.hephaestus.reviews.spi.DeveloperPracticeStandings;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.spi.ProblemHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryEntry;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultHistoryQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewAssignmentQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.Severity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest.Access;
import de.tum.cit.aet.hephaestus.work.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.io.IOException;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

class ResultHistoryContentSourceTest extends BaseUnitTest {
    private final ProblemAnswers answers = mock(ProblemAnswers.class);

    @Test
    void shouldNameAnAnsweredProblemWithoutItsWordsAndKeepTheOutcomeAndTheOtherProblems() {
        var results = mock(ResultHistoryQuery.class);
        UUID id = UUID.randomUUID();
        UUID answered = UUID.randomUUID();
        UUID open = UUID.randomUUID();
        var entry = notMet(
                id,
                new ItemRef(1, 41, new ItemKind("scm.pull_request"), 421L, null, null),
                Instant.parse("2026-11-01T22:30:48Z"),
                "v1");
        when(entry.problems())
                .thenReturn(List.of(
                        new ProblemHistoryEntry(answered, Severity.MAJOR, "The answered point.", "src/app.ts", 53),
                        new ProblemHistoryEntry(open, Severity.MINOR, "The open point.", "src/app.ts", 80)));
        when(results.forDeveloper(eq(1L), eq(2L), any(), eq(91))).thenReturn(List.of(entry));
        when(results.find(1, id, 2, SourceUsePurpose.CONVERSATIONAL_MENTORING)).thenReturn(Optional.of(entry));
        when(answers.answeredNow(1L, 2L, List.of(answered, open)))
                .thenReturn(Map.of(answered, FeedbackResolution.NOT_APPLICABLE));
        var source = source(results, mock(RegisteredItemLabels.class));

        var row = source.buildPayload(1L, 2L).path("results").get(0);

        assertThat(row.path("outcome").asString()).isEqualTo("NOT_MET");
        assertThat(row.has("summary"))
                .as("the words of the result can state the answered problem")
                .isFalse();
        assertThat(row.path("problems").get(0))
                .isEqualTo(new JsonMapper()
                        .readTree("{\"problemId\":\"" + answered
                                + "\",\"developerResponse\":{\"resolution\":\"NOT_APPLICABLE\"}}"));
        assertThat(row.path("problems").get(1).path("summary").asString()).isEqualTo("The open point.");
        assertThat(row.path("problems").get(1).has("developerResponse")).isFalse();

        var detail = source.inspect(1, 2, id).path("result");

        assertThat(detail.path("summary").asString()).isEqualTo("The description omits why.");
        assertThat(detail.path("problems").get(0).path("summary").asString()).isEqualTo("The answered point.");
        assertThat(detail.path("problems")
                        .get(0)
                        .path("developerResponse")
                        .path("resolution")
                        .asString())
                .isEqualTo("NOT_APPLICABLE");
    }

    @Test
    void shouldListEachResultWithItsIdAndThePracticePageWordsWhenTheWordsMayBeCopied() {
        var results = mock(ResultHistoryQuery.class);
        var pullRequest = new ItemRef(1, 41, new ItemKind("scm.pull_request"), 421L, null, null);
        UUID shownId = UUID.randomUUID();
        UUID problemId = UUID.randomUUID();
        var shown = notMet(shownId, pullRequest, Instant.parse("2026-11-01T22:30:48Z"), "v1");
        when(shown.problems())
                .thenReturn(List.of(new ProblemHistoryEntry(
                        problemId, Severity.MAJOR, "The catch block drops the error.", "src/app.ts", 53)));
        var withheld = mock(ResultHistoryEntry.class);
        when(withheld.developerAccountId()).thenReturn(2L);
        when(withheld.item()).thenReturn(pullRequest);
        when(withheld.origin()).thenReturn(ReviewOrigin.REQUEST);
        when(results.forDeveloper(eq(1L), eq(2L), any(), eq(91))).thenReturn(List.of(shown, withheld));
        when(results.find(1, shownId, 2, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .thenReturn(Optional.of(shown));
        var source = source(results, mock(RegisteredItemLabels.class));

        var payload = source.buildPayload(1L, 2L);
        assertThat(payload.path("coverage").path("omittedForSource").asInt()).isEqualTo(1);
        var rows = payload.path("results");
        var shownRow = rows.get(0);

        assertThat(shownRow.path("resultId").asString()).isEqualTo(shownId.toString());
        assertThat(shownRow.path("practiceName").asString()).isEqualTo("Explains why");
        assertThat(shownRow.path("summary").asString()).isEqualTo("The description omits why.");
        var problem = shownRow.path("problems").get(0);
        assertThat(problem.path("problemId").asString()).isEqualTo(problemId.toString());
        assertThat(problem.path("severity").asString()).isEqualTo("MAJOR");
        assertThat(problem.path("summary").asString()).isEqualTo("The catch block drops the error.");
        assertThat(problem.path("path").asString()).isEqualTo("src/app.ts");
        assertThat(problem.path("startLine").asInt()).isEqualTo(53);
        assertThat(source.inspect(1, 2, shownId).path("result").path("problems"))
                .as("the overview lists the problems in the shape of the detail")
                .isEqualTo(shownRow.path("problems"));

        assertThat(rows).hasSize(1);
        var listed = mock(ConversationContextRequest.Sources.class);
        source.contribute(
                new ConversationContextRequest(1L, 2L, UUID.randomUUID(), null, Access.FULL, listed), new HashMap<>());
        verify(listed).result(shownId, ResultHistoryContentSource.OUTPUT_KEY);
        verifyNoMoreInteractions(listed);
        var read = mock(ConversationContextRequest.Sources.class);
        String path = ResultHistoryContentSource.resourceOf(shownId);
        assertThat(source.read(1L, 2L, path, read)).isPresent();
        verify(read).result(shownId, path);
    }

    @Test
    void detailLeavesTheReviewScopeOutOfConversation() throws IOException {
        var results = mock(ResultHistoryQuery.class);
        UUID id = UUID.randomUUID();
        var shown = entry(id, new ItemRef(1, 41, new ItemKind("scm.pull_request"), 421L, null, null));
        var stored = new JsonMapper()
                .readTree(new ClassPathResource("practice-results/scoped-met.json").getContentAsByteArray())
                .path("coverage");
        when(shown.coverage()).thenReturn(stored);
        when(results.find(1, id, 2, SourceUsePurpose.CONVERSATIONAL_MENTORING)).thenReturn(Optional.of(shown));

        var detail = source(results, mock(RegisteredItemLabels.class))
                .inspect(1, 2, id)
                .path("result")
                .path("coverage");

        assertThat(detail.has("scope")).isFalse();
        assertThat(detail.has("scopeRequired")).isFalse();
        assertThat(detail.path("receipts")).isEqualTo(stored.path("receipts"));
    }

    /** The history that the composer reads keeps the exact quotes. A conversation gets them without a key. */
    @Test
    void shouldShowNoKeyOfAQuoteAnExampleOrASearchInAConversation() {
        var results = mock(ResultHistoryQuery.class);
        UUID id = UUID.randomUUID();
        var stored = entry(id, new ItemRef(1, 41, new ItemKind("scm.pull_request"), 421L, null, null));
        var key = "glpat" + "-" + "a1B2c3D4e5F6g7H8i9J0";
        var json = new JsonMapper();
        when(stored.evidence())
                .thenReturn(json.readTree("{\"citations\":[{\"quote\":\"TOKEN=@\"}]}".replace("@", key)));
        when(stored.example()).thenReturn(json.readTree("{\"citation\":{\"quote\":\"TOKEN=@\"}}".replace("@", key)));
        when(stored.coverage()).thenReturn(json.readTree("""
            {"source":"host","complete":true,"reads":1,"truncatedReads":0,"failedReads":0,
             "receipts":[{"sourceKind":"scm.repository.tree","sourcePath":"repos/HEAD","path":".","version":"v1",
                          "status":"SEARCHED","pattern":"\\\\b@","matches":0}]}
            """.replace("@", key)));
        when(results.find(1, id, 2, SourceUsePurpose.CONVERSATIONAL_MENTORING)).thenReturn(Optional.of(stored));

        var detail = source(results, mock(RegisteredItemLabels.class))
                .inspect(1, 2, id)
                .path("result");

        assertThat(detail.at("/evidence/citations/0/quote").asString()).isEqualTo("TOKEN=glpat-***");
        assertThat(detail.at("/example/citation/quote").asString()).isEqualTo("TOKEN=glpat-***");
        assertThat(detail.at("/coverage/receipts/0/pattern").asString()).isEqualTo("\\bglpat-***");
    }

    @Test
    void detailRechecksTheViewerAndDeveloperWithoutDisclosingOtherResults() {
        var results = mock(ResultHistoryQuery.class);
        UUID id = UUID.randomUUID();
        var entry = mock(ResultHistoryEntry.class);
        when(entry.copyAuthorityComplete()).thenReturn(true);
        when(entry.developerAccountId()).thenReturn(9L);
        when(results.find(1, id, 2, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .thenReturn(Optional.of(entry))
                .thenReturn(Optional.empty());
        var source = source(results, mock(RegisteredItemLabels.class));
        assertThat(source.inspect(1, 2, id).path("status").asString()).isEqualTo("NOT_FOUND");
        assertThat(source.inspect(1, 2, id).path("status").asString()).isEqualTo("NOT_FOUND");
    }

    @Test
    void shouldNameTheReviewedWorkOnEachRowAndInTheDetailWhenItsSourceNamesIt() {
        var results = mock(ResultHistoryQuery.class);
        var labels = mock(RegisteredItemLabels.class);
        UUID named = UUID.randomUUID();
        UUID unnamed = UUID.randomUUID();
        var pullRequest = new ItemRef(1, 41, new ItemKind("scm.pull_request"), 421L, null, null);
        var gone = new ItemRef(1, 42, new ItemKind("scm.issue"), 422L, null, null);
        var first = entry(named, pullRequest);
        var second = entry(unnamed, gone);
        when(results.forDeveloper(eq(1L), eq(2L), any(), eq(91))).thenReturn(List.of(first, second));
        when(results.find(1, named, 2, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .thenReturn(Optional.of(first));
        var label = new ItemLabel(
                41,
                "#421",
                "Add retry",
                "pull request",
                421,
                "org/repo",
                "https://example.com/pr/421",
                IntegrationKind.GITHUB);
        when(labels.modelLabels(1, List.of(pullRequest, gone))).thenReturn(Map.of(41L, label));
        when(labels.modelLabels(1, List.of(pullRequest))).thenReturn(Map.of(41L, label));
        var source = source(results, labels);

        var rows = source.buildPayload(1L, 2L).path("results");
        assertThat(rows.get(0).path("work").path("number").asInt()).isEqualTo(421);
        assertThat(rows.get(0).path("work").path("url").asString()).isEqualTo("https://example.com/pr/421");
        assertThat(rows.get(1).has("work")).isFalse();
        assertThat(source.inspect(1, 2, named)
                        .path("result")
                        .path("work")
                        .path("number")
                        .asInt())
                .isEqualTo(421);
    }

    /** Work without a number is named by its kind. */
    @Test
    void shouldNameTheReviewedWorkByItsReferenceAndNotByItsTitleInOverviewAndDetail() {
        var results = mock(ResultHistoryQuery.class);
        var labels = mock(RegisteredItemLabels.class);
        var pullRequest = new ItemRef(1, 41, new ItemKind("scm.pull_request"), 421L, null, null);
        var document = new ItemRef(1, 42, new ItemKind("docs.document"), 422L, null, null);
        UUID numbered = UUID.randomUUID();
        UUID unnumbered = UUID.randomUUID();
        var first = entry(numbered, pullRequest);
        var second = entry(unnumbered, document);
        when(results.forDeveloper(eq(1L), eq(2L), any(), eq(91))).thenReturn(List.of(first, second));
        when(results.find(1, numbered, 2, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .thenReturn(Optional.of(first));
        when(results.find(1, unnumbered, 2, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .thenReturn(Optional.of(second));
        var named = Map.of(
                41L,
                new ItemLabel(
                        41,
                        "!421",
                        "Pair with Alex Example",
                        "merge request",
                        421,
                        "org/repo",
                        "https://example.com/mr/421",
                        IntegrationKind.GITLAB),
                42L,
                new ItemLabel(
                        42,
                        "Notes for Alex Example",
                        "Notes for Alex Example",
                        "document",
                        null,
                        "Handbook",
                        null,
                        IntegrationKind.OUTLINE));
        when(labels.modelLabels(eq(1L), any())).thenReturn(named);
        var source = source(results, labels);

        var overview = source.buildPayload(1L, 2L);
        var numberedDetail = source.inspect(1, 2, numbered);
        var unnumberedDetail = source.inspect(1, 2, unnumbered);

        for (var read : List.of(overview, numberedDetail, unnumberedDetail))
            assertThat(read.toString()).doesNotContain("Alex Example");
        var json = new JsonMapper();
        for (var work : List.of(overview.at("/results/0/work"), numberedDetail.at("/result/work")))
            assertThat(work)
                    .isEqualTo(json.readTree(
                            "{\"title\":\"!421\",\"number\":421,\"url\":\"https://example.com/mr/421\"}"));
        for (var work : List.of(overview.at("/results/1/work"), unnumberedDetail.at("/result/work")))
            assertThat(work).isEqualTo(json.readTree("{\"title\":\"document\"}"));
    }

    @Test
    void shouldCarryTheRecordedEndToOverviewAndDetailWhenAResultEnded() {
        var results = mock(ResultHistoryQuery.class);
        var pullRequest = new ItemRef(1, 41, new ItemKind("scm.pull_request"), 421L, null, null);
        UUID endedId = UUID.randomUUID();
        UUID openId = UUID.randomUUID();
        Instant endedAt = Instant.parse("2026-10-15T11:30:00Z");
        var ended = notMet(
                endedId,
                pullRequest,
                Instant.parse("2026-10-14T09:00:00Z"),
                "scm.pull_request:v1:" + "a".repeat(40) + ":" + "b".repeat(40) + ":" + "c".repeat(64));
        when(ended.endedAt()).thenReturn(endedAt);
        when(ended.endReason()).thenReturn(ResultEndReason.WORK_CHANGED);
        var open = notMet(
                openId,
                pullRequest,
                Instant.parse("2026-10-16T08:00:00Z"),
                "scm.pull_request:v1:" + "a".repeat(40) + ":" + "d".repeat(40) + ":" + "e".repeat(64));
        when(results.forDeveloper(eq(1L), eq(2L), any(), eq(91))).thenReturn(List.of(open, ended));
        when(results.find(1, endedId, 2, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .thenReturn(Optional.of(ended));
        when(results.find(1, openId, 2, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .thenReturn(Optional.of(open));
        var source = source(results, mock(RegisteredItemLabels.class));

        var rows = source.buildPayload(1L, 2L).path("results");
        var openRow = rows.get(0);
        var endedRow = rows.get(1);
        var openDetail = source.inspect(1, 2, openId).path("result");
        var endedDetail = source.inspect(1, 2, endedId).path("result");

        for (var row : List.of(endedRow, endedDetail)) {
            assertThat(row.path("resultId").asString()).isEqualTo(endedId.toString());
            assertThat(row.path("outcome").asString()).isEqualTo("NOT_MET");
            assertThat(row.path("summary").asString()).isEqualTo("The description omits why.");
            assertThat(row.path("endedAt").asString()).isEqualTo(endedAt.toString());
            assertThat(row.path("endReason").asString()).isEqualTo("WORK_CHANGED");
        }
        for (var row : List.of(openRow, openDetail)) {
            assertThat(row.path("resultId").asString()).isEqualTo(openId.toString());
            assertThat(row.path("outcome").asString()).isEqualTo("NOT_MET");
            assertThat(row.has("endedAt")).isFalse();
            assertThat(row.has("endReason")).isFalse();
            assertThat(row.toString()).doesNotContain("CURRENT").doesNotContain("REPAIRED");
        }
    }

    @Test
    void
            shouldStateTheCaptureTimeWhatWasNotReadAndTheStoredWorkComparisonAlikeInOverviewAndDetailWhenTheWordsMayBeCopied() {
        var results = mock(ResultHistoryQuery.class);
        UUID id = UUID.randomUUID();
        Instant capturedAt = Instant.parse("2026-10-14T08:45:00Z");
        var entry = notMet(
                id,
                new ItemRef(1, 41, new ItemKind("scm.pull_request"), 421L, null, null),
                Instant.parse("2026-10-14T09:00:00Z"),
                "opaque-version");
        when(entry.capturedAt()).thenReturn(capturedAt);
        when(entry.notRead()).thenReturn("Some messages were not read.");
        when(entry.storedWorkVersion()).thenReturn(ResultHistoryEntry.StoredWorkVersion.DIFFERENT);
        when(results.forDeveloper(eq(1L), eq(2L), any(), eq(91))).thenReturn(List.of(entry));
        when(results.find(1, id, 2, SourceUsePurpose.CONVERSATIONAL_MENTORING)).thenReturn(Optional.of(entry));
        var source = source(results, mock(RegisteredItemLabels.class));

        var row = source.buildPayload(1L, 2L).path("results").get(0);
        var detail = source.inspect(1, 2, id).path("result");

        for (var shown : List.of(row, detail)) {
            assertThat(shown.path("capturedAt").asString()).isEqualTo(capturedAt.toString());
            assertThat(shown.path("notRead").asString()).isEqualTo("Some messages were not read.");
            assertThat(shown.path("recordedAt").asString()).isEqualTo("2026-10-14T09:00:00Z");
            assertThat(shown.path("storedWorkVersion").asString()).isEqualTo("DIFFERENT");
            assertThat(shown.path("itemVersion").asString()).isEqualTo("opaque-version");
            assertThat(shown.path("outcome").asString()).isEqualTo("NOT_MET");
            assertThat(shown.has("endedAt")).isFalse();
        }
    }

    private ResultHistoryContentSource source(ResultHistoryQuery results, RegisteredItemLabels labels) {
        return new ResultHistoryContentSource(
                assessments(results, labels),
                answers,
                new JsonMapper(),
                new HistoryCopies(mock(PersonDataCopyRecorder.class)),
                mock(ConversationConsentGate.class));
    }

    private static PracticeAssessments assessments(ResultHistoryQuery results, RegisteredItemLabels labels) {
        return new PracticeAssessments(
                results,
                mock(ReviewAssignmentQuery.class),
                labels,
                mock(DeveloperPracticeStandings.class),
                mock(TeamObservationReads.class));
    }

    private static ResultHistoryEntry notMet(UUID id, ItemRef item, Instant recordedAt, String itemVersion) {
        var entry = mock(ResultHistoryEntry.class);
        when(entry.resultId()).thenReturn(id);
        when(entry.reviewId()).thenReturn(UUID.randomUUID());
        when(entry.practiceSlug()).thenReturn("explains-why");
        lenient().when(entry.practiceName()).thenReturn("Explains why");
        when(entry.itemId()).thenReturn(item.itemId());
        when(entry.itemKind()).thenReturn(item.kind().value());
        when(entry.itemVersion()).thenReturn(itemVersion);
        when(entry.outcome()).thenReturn(ResultOutcome.NOT_MET);
        when(entry.recordedAt()).thenReturn(recordedAt);
        when(entry.item()).thenReturn(item);
        when(entry.copyAuthorityComplete()).thenReturn(true);
        when(entry.developerAccountId()).thenReturn(2L);
        // Read only where copy authority allows the result's words.
        lenient().when(entry.summary()).thenReturn("The description omits why.");
        lenient().when(entry.explanation()).thenReturn("The captured description names the change but not its reason.");
        lenient().when(entry.storedWorkVersion()).thenReturn(ResultHistoryEntry.StoredWorkVersion.UNKNOWN);
        return entry;
    }

    private static ResultHistoryEntry entry(UUID id, ItemRef item) {
        var entry = mock(ResultHistoryEntry.class);
        when(entry.resultId()).thenReturn(id);
        when(entry.reviewId()).thenReturn(UUID.randomUUID());
        when(entry.recordedAt()).thenReturn(Instant.now());
        when(entry.outcome()).thenReturn(ResultOutcome.MET);
        when(entry.itemId()).thenReturn(item.itemId());
        when(entry.item()).thenReturn(item);
        when(entry.copyAuthorityComplete()).thenReturn(true);
        when(entry.developerAccountId()).thenReturn(2L);
        when(entry.storedWorkVersion()).thenReturn(ResultHistoryEntry.StoredWorkVersion.UNKNOWN);
        when(entry.itemKind()).thenReturn(item.kind().value());
        return entry;
    }
}
