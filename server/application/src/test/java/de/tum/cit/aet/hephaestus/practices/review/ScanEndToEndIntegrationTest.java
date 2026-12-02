package de.tum.cit.aet.hephaestus.practices.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.review.ReviewSandboxStub.Judged;
import de.tum.cit.aet.hephaestus.practices.review.ReviewSandboxStub.Judgement;
import de.tum.cit.aet.hephaestus.practices.review.report.ProblemComparison;
import de.tum.cit.aet.hephaestus.practices.review.report.ScanReportService;
import de.tum.cit.aet.hephaestus.practices.scan.dto.JudgedScanReportItemDTO;
import de.tum.cit.aet.hephaestus.practices.spi.CitationProof;
import de.tum.cit.aet.hephaestus.practices.spi.CitationVerificationStatus;
import de.tum.cit.aet.hephaestus.practices.spi.EvidenceCitation;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.practices.spi.StateBasis;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * A scan that an admin requests runs end to end against a local repository: it pins the default branch, enumerates the
 * files that each practice selects, measures each file in a sandbox, admits the results, and closes with its report
 * and SARIF.
 */
@Tag("integration")
class ScanEndToEndIntegrationTest extends ScanEndToEndFixtures {

    @Autowired
    private ScanReportService scanReports;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldCloseARequestedScanCompleteWithItsFileProblemsAndSarif() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n", "src/Util.java", "class Util {}\n"));
        var practice = practice(upstream.workspace(), "clear-files", List.of("src/**"), List.of());
        sandbox.judgeFiles((slug, path) ->
                path.equals("src/Util.java") ? Judgement.notMet("Name what the helper is for") : Judgement.met());

        var scan = scan(upstream, false, practice);

        assertThat(awaitClosed(scan))
                .as("%s", sandbox.calls)
                .containsEntry("status", "COMPLETE")
                .containsEntry("stop_reason", null);
        assertThat(sandbox.judged)
                .containsExactlyInAnyOrder(
                        new Judged("clear-files", "src/Main.java"), new Judged("clear-files", "src/Util.java"));
        assertThat(items(scan))
                .hasOnlyElementsOfType(JudgedScanReportItemDTO.class)
                .map(item -> (JudgedScanReportItemDTO) item)
                .extracting(
                        item -> item.item().path(),
                        JudgedScanReportItemDTO::practiceSlug,
                        JudgedScanReportItemDTO::outcome,
                        JudgedScanReportItemDTO::problemCount)
                .containsExactlyInAnyOrder(
                        tuple("src/Main.java", "clear-files", ResultOutcome.MET, 0),
                        tuple("src/Util.java", "clear-files", ResultOutcome.NOT_MET, 1));
        assertThat(problems(scan)).singleElement().satisfies(problem -> {
            assertThat(problem.item().path()).isEqualTo("src/Util.java");
            assertThat(problem.practiceSlug()).isEqualTo("clear-files");
            assertThat(problem.problem().summary()).isEqualTo("Name what the helper is for");
        });

        var run = mapper.readTree(sarif(scan)).path("runs").path(0);
        assertThat(run.path("versionControlProvenance")
                        .path(0)
                        .path("revisionId")
                        .asString())
                .isEqualTo(upstream.commit());
        assertThat(run.path("invocations").path(0).path("executionSuccessful").asBoolean())
                .isTrue();
        assertThat(run.path("properties").path("hephaestus").path("scanId").asString())
                .isEqualTo("scanId");
        assertThat(run.path("results")).singleElement().satisfies(result -> {
            assertThat(result.path("ruleId").asString()).isEqualTo("clear-files");
            assertThat(result.path("message").path("text").asString()).isEqualTo("Name what the helper is for");
            var location = result.path("locations").path(0).path("physicalLocation");
            assertThat(location.path("artifactLocation").path("uri").asString()).isEqualTo("src/Util.java");
            assertThat(location.path("region").path("snippet").path("text").asString())
                    .isEqualTo("class Util {}");
            assertThat(result.path("properties").path("problemId").asString()).isEqualTo("problemId");
            assertThat(result.path("properties").path("resultId").asString()).isEqualTo("resultId");
        });
    }

    /**
     * SARIF locates each problem in a file. A practice of the repository itself has none, so its problem stays in the
     * report, and the export counts it apart and lists the same results, baseline and listing as without it (ADR 0167
     * decision 5). The repository's practice is new to the scan, so the report compares as mixed, while the file
     * practice still compares with the earlier scan.
     */
    @Test
    void shouldExportOnlyTheFileProblemsWhenTheScanAlsoJudgedTheRepository() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n", "src/Util.java", "class Util {}\n"));
        var practice = practice(upstream.workspace(), "clear-files", List.of("src/**"), List.of());
        sandbox.judgeFiles((slug, path) ->
                path.equals("src/Util.java") ? Judgement.notMet("Name what the helper is for") : Judgement.met());
        var first = scan(upstream, false, practice);
        assertThat(awaitClosed(first)).as("%s", sandbox.calls).containsEntry("status", "COMPLETE");
        var scan = scan(upstream, false, practice);
        assertThat(awaitClosed(scan)).as("%s", sandbox.calls).containsEntry("status", "COMPLETE");
        assertThat(baseline(scan)).isEqualTo(first.id());
        var filesOnly = mapper.readTree(sarif(scan)).path("runs").path(0);
        assertThat(filesOnly.has("baselineGuid"))
                .as("the file practice compares with the first scan")
                .isTrue();

        notMetOnTheRepository(scan, repositoryPractice(upstream.workspace(), "ci-runs-the-tests"));
        // The planner does not plan a practice of the repository yet, so this freezes the report again, as the
        // closure does, now that the scan has one.
        transactions.executeWithoutResult(status -> scanReports.freeze(scan.workspaceId(), scan.id()));
        assertThat(jdbc.queryForObject(
                        "SELECT report->>'comparison' FROM review WHERE id = ?", String.class, scan.id()))
                .isEqualTo("MIXED");

        var both = mapper.readTree(sarif(scan)).path("runs").path(0);
        assertThat(both.path("results")).isEqualTo(filesOnly.path("results"));
        assertThat(both.path("tool"))
                .as("the rules name the file practice only")
                .isEqualTo(filesOnly.path("tool"));
        assertThat(both.path("baselineGuid")).isEqualTo(filesOnly.path("baselineGuid"));
        assertThat(both.path("invocations")).isEqualTo(filesOnly.path("invocations"));
        for (var fact : List.of("listingComplete", "complete", "comparisonReasons"))
            assertThat(both.path("properties").path("hephaestus").path(fact))
                    .as(fact)
                    .isEqualTo(filesOnly.path("properties").path("hephaestus").path(fact));
        var counts = both.path("properties").path("hephaestus").path("counts");
        assertThat(counts.path("excludedItemLevelProblems").asLong()).isOne();
        assertThat(counts.path("exportedProblems").asLong()).isOne();
        assertThat(filesOnly
                        .path("properties")
                        .path("hephaestus")
                        .path("counts")
                        .has("excludedItemLevelProblems"))
                .as("a scan of files only exports what it did before")
                .isFalse();
        assertThat(items(scan))
                .as("the report lists the repository's pair, which names no file")
                .filteredOn(JudgedScanReportItemDTO.class::isInstance)
                .map(JudgedScanReportItemDTO.class::cast)
                .filteredOn(item -> item.item().kind().equals("scm.repository"))
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.item().path()).isNull();
                    assertThat(item.outcome()).isEqualTo(ResultOutcome.NOT_MET);
                });
    }

    /** Adds to the closed scan a practice of the repository itself, judged Not met with one problem. */
    private void notMetOnTheRepository(Scan scan, Practice practice) {
        var review = jdbc.queryForMap("SELECT item_id, item_version FROM review WHERE id = ?", scan.id());
        long repository = ((Number) Objects.requireNonNull(review.get("item_id"))).longValue();
        var commit = (String) Objects.requireNonNull(review.get("item_version"));
        var source = new SourceKind("scm.repository.tree");
        var quote = "class Main {}";
        var hash = ProblemComparison.sha256(quote);
        var citation = new EvidenceCitation(
                source,
                "inputs/sources/tree",
                "src/Main.java",
                CitationSide.NEW,
                commit,
                1,
                1,
                quote,
                new CitationProof(CitationVerificationStatus.VERIFIED, hash, hash));
        var result = UUID.randomUUID();
        // One statement list is one transaction, so the result has its problem when the deferred checks run.
        jdbc.execute("""
                INSERT INTO review_practice(review_id, workspace_id, practice_id, practice_version_id, status, level,
                                            method)
                SELECT '%1$s', %2$d, %3$d, %4$d, 'DONE', 'ITEM', method FROM review_practice
                WHERE review_id = '%1$s' LIMIT 1;
                INSERT INTO review_item(review_id, workspace_id, practice_id, item_id, item_version)
                VALUES ('%1$s', %2$d, %3$d, %5$d, '%6$s');
                INSERT INTO result(id, workspace_id, review_id, practice_id, practice_version_id, item_id, item_version,
                                   outcome, severity, summary, coverage, recorded_at)
                VALUES ('%7$s', %2$d, '%1$s', %3$d, %4$d, %5$d, '%6$s', 'NOT_MET', 'MAJOR',
                        'The tests do not run', '{}', now());
                INSERT INTO problem(id, workspace_id, result_id, position, key, severity, summary, explanation,
                                    citations, basis)
                VALUES (gen_random_uuid(), %2$d, '%7$s', 0, 'ci-missing', 'MAJOR', 'Run the tests on every change',
                        'No workflow runs the tests.', '%8$s'::jsonb, '%9$s'::jsonb);
                UPDATE review_item SET state = 'JUDGED', result_id = '%7$s'
                WHERE review_id = '%1$s' AND practice_id = %3$d AND item_id = %5$d;
                """.formatted(
                        scan.id(),
                        scan.workspaceId(),
                        practice.getId(),
                        practice.getCurrentVersion().getId(),
                        repository,
                        commit,
                        result,
                        mapper.writeValueAsString(List.of(citation)),
                        mapper.writeValueAsString(new StateBasis("No workflow runs the tests."))));
    }

    @Test
    void shouldReviewOnlyTheFilesThatThePracticeIncludes() throws Exception {
        var upstream = upstream(Map.of(
                "src/Main.java", "class Main {}\n",
                "src/generated/Generated.java", "class Generated {}\n",
                "docs/Guide.md", "# Guide\n"));
        var practice = practice(upstream.workspace(), "clear-sources", List.of("src/**"), List.of("src/generated/**"));
        sandbox.judgeFiles((slug, path) -> Judgement.met());

        var scan = scan(upstream, true, practice);

        assertThat(awaitClosed(scan))
                .as("%s", sandbox.calls)
                .containsEntry("status", "COMPLETE")
                .containsEntry("stop_reason", null);
        assertThat(sandbox.judged).containsExactly(new Judged("clear-sources", "src/Main.java"));
        assertThat(items(scan))
                .hasOnlyElementsOfType(JudgedScanReportItemDTO.class)
                .map(item -> (JudgedScanReportItemDTO) item)
                .extracting(item -> item.item().path(), JudgedScanReportItemDTO::outcome)
                .containsExactly(tuple("src/Main.java", ResultOutcome.MET));
        assertThat(problems(scan)).isEmpty();
        assertThat(mapper.readTree(sarif(scan)).path("runs").path(0).path("results"))
                .isEmpty();
    }

    /** The two helpers of a later commit and a cut budget: the scan pins the pushed commit and stops after one file. */
    @Test
    void shouldEndPartialForItsBudgetWhenTheFirstFileOfThePushedCommitSpentIt() throws Exception {
        var upstream = upstream(Map.of("src/Main.java", "class Main {}\n"));
        String pushed = push(upstream, Map.of("src/Util.java", "class Util {}\n"));
        var practice = practice(upstream.workspace(), "clear-files", List.of("src/**"), List.of());
        sandbox.judgeFiles((slug, path) -> Judgement.met());

        var scan = scan(upstream, false, oneFileBudget(), practice);

        assertThat(awaitClosed(scan))
                .as("%s", sandbox.calls)
                .containsEntry("status", "PARTIAL")
                .containsEntry("stop_reason", "BUDGET");
        assertThat(jdbc.queryForObject("SELECT item_version FROM review WHERE id = ?", String.class, scan.id()))
                .isEqualTo(pushed);
        assertThat(sandbox.judged).hasSize(1);
        assertThat(items(scan))
                .map(item -> mapper.<JsonNode>valueToTree(item).path("status").asString())
                .containsExactlyInAnyOrder("JUDGED", "NOT_REVIEWED");
    }
}
