package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabTestReports.cases;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabTestReports.report;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabTestReports.summary;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Part;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.PartRef;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Report;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLPipeline;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLPipelineMergeRequestEventType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GitLabChecksTest extends BaseUnitTest {
    private static final URI ORIGIN = URI.create("https://gitlab.example.org");
    private static final GitLabSelection.Work WORK = new GitLabSelection.Work(
            new Requests.Receiver(1, 2),
            "3",
            "gitlab.merge_request",
            4,
            5,
            "group/project",
            9,
            6,
            7,
            "source-sha",
            "now",
            "Fix",
            "",
            Set.of(),
            "OPEN",
            Instant.EPOCH,
            null,
            null,
            List.of(),
            null,
            "base");
    private static final Address JOBS = Address.item(WORK.kind(), WORK.id()).parts(PartType.CI_JOB);
    private static final Report FIRST = new Report(WORK.path(), WORK.iid(), Optional.empty(), Optional.empty());
    private static final Report JOB = new Report(WORK.path(), WORK.iid(), Optional.of("88"), Optional.empty());
    private final Requests.ConnectionClient client = mock();
    private final ConnectionClients clients = mock();
    private final GitLabChecks checks = new GitLabChecks(clients);

    @BeforeEach
    void connect() {
        when(clients.open(WORK.receiver())).thenReturn(client);
    }

    private void serve(Report request, GLPipeline pipeline) {
        var response = report("gid://gitlab/Project/5", "gid://gitlab/MergeRequest/4", WORK.version(), pipeline);
        when(client.send(GitLabWorkRequests.TESTS, request)).thenReturn(response);
    }

    @Test
    void checksJobVisibilityAgainAndRejectsAnotherProjectAtTheSamePath() {
        var visible = ScriptedGraphQlClient.respond(
                        Map.of("project.id", "gid://gitlab/Project/5", "project.publicJobs", true))
                .blockOptional()
                .orElseThrow();
        var hidden = ScriptedGraphQlClient.respond(
                        Map.of("project.id", "gid://gitlab/Project/5", "project.publicJobs", false))
                .blockOptional()
                .orElseThrow();
        var other = ScriptedGraphQlClient.respond(
                        Map.of("project.id", "gid://gitlab/Project/55", "project.publicJobs", true))
                .blockOptional()
                .orElseThrow();
        for (var response : List.of(visible, hidden, other))
            when(response.isValid()).thenReturn(true);
        when(client.send(GitLabWorkRequests.JOB_VISIBILITY, WORK.path()))
                .thenReturn(visible)
                .thenReturn(hidden)
                .thenReturn(other)
                .thenThrow(new SecurityException());
        assertThat(checks.visibleToProjectReaders(WORK)).isTrue();
        assertThat(checks.visibleToProjectReaders(WORK)).isFalse();
        assertThat(checks.visibleToProjectReaders(WORK)).isFalse();
        assertThat(checks.visibleToProjectReaders(WORK)).isFalse();
    }

    @Test
    void followsBothCursorsAndBindsAFailureToTheTestedCommitAndAttempt() {
        serve(FIRST, summary(1, Optional.of("suite")));
        serve(
                new Report(WORK.path(), WORK.iid(), Optional.empty(), Optional.of("suite")),
                summary(1, Optional.empty()));
        serve(JOB, cases(JOB.jobId(), Optional.of("case")));
        serve(
                new Report(WORK.path(), WORK.iid(), JOB.build(), Optional.of("case")),
                cases(JOB.jobId(), Optional.empty()));
        var answer = (Content) checks.open(WORK, ORIGIN, JOBS);
        assertThat(answer.gap()).isEmpty();
        assertThat(answer.value().fields())
                .containsEntry("commit", "source-sha")
                .containsEntry("tested", "MERGED_RESULT")
                .containsEntry("testedCommit", "merge-sha");
        assertThat(answer.value().parts()).singleElement().satisfies(job -> {
            assertThat(job.ref()).isEqualTo(PartRef.of(PartType.CI_JOB, "verify"));
            assertThat(job.content())
                    .contains("QueueTest.rejectsDuplicate", "Expected 2 but got 3")
                    .doesNotContain("Frame", "user input");
            assertThat(job.fields()).containsEntry("attempt", JOB.jobId());
            assertThat(job.links()).containsExactly(ORIGIN.resolve("/group/project/-/jobs/88"));
        });
    }

    @Test
    void discardsCasesIfThePipelineChangesBetweenPages() {
        serve(FIRST, summary(1, Optional.empty()));
        var second = cases(JOB.jobId(), Optional.empty());
        second.setId("gid://gitlab/Ci::Pipeline/100");
        serve(JOB, second);
        assertThat(checks.open(WORK, ORIGIN, JOBS)).isEqualTo(Gap.UNAVAILABLE);
    }

    @Test
    void keepsJobsWithTheSameNameSeparateOnAMergeTrain() {
        var summary = summary(2, Optional.empty());
        summary.setMergeRequestEventType(GLPipelineMergeRequestEventType.MERGE_TRAIN);
        summary.getTestReportSummary().getTestSuites().getNodes().getFirst().setBuildIds(List.of("88", "89"));
        serve(FIRST, summary);
        serve(JOB, cases(JOB.jobId(), Optional.empty()));
        var other = new Report(WORK.path(), WORK.iid(), Optional.of("89"), Optional.empty());
        var next = cases(JOB.jobId(), Optional.empty());
        next.getJob().setId(other.jobId());
        next.getJob().setWebPath("/group/project/-/jobs/89");
        serve(other, next);

        var answer = (Content) checks.open(WORK, ORIGIN, JOBS);
        assertThat(answer.gap()).isEmpty();
        assertThat(answer.value().fields())
                .containsEntry("commit", "source-sha")
                .containsEntry("tested", "MERGE_TRAIN")
                .containsEntry("testedCommit", "merge-sha");
        var parts = answer.value().parts();
        assertThat(parts).extracting(Part::partKey).containsExactly("verify", "verify #2");
        assertThat(parts.get(0).fields()).containsEntry("attempt", JOB.jobId());
        assertThat(parts.get(1).fields()).containsEntry("attempt", other.jobId());
        assertThat(parts.get(1).links()).containsExactly(ORIGIN.resolve("/group/project/-/jobs/89"));
    }

    @Test
    void aRetriedAttemptDoesNotSupplyTheCurrentFailure() {
        serve(FIRST, summary(1, Optional.empty()));
        var attempt = cases(JOB.jobId(), Optional.empty());
        attempt.getJob().setRetried(true);
        serve(JOB, attempt);
        var answer = (Content) checks.open(WORK, ORIGIN, JOBS);
        assertThat(answer.gap()).contains(Gap.INCOMPLETE);
        assertThat(answer.value().parts()).isEmpty();
    }

    @Test
    void aDetachedPipelineForAnotherHeadIsNotCurrent() {
        var source = summary(0, Optional.empty());
        source.setMergeRequestEventType(GLPipelineMergeRequestEventType.DETACHED);
        serve(FIRST, source);
        assertThat(checks.open(WORK, ORIGIN, JOBS)).isEqualTo(Gap.UNAVAILABLE);
    }

    @Test
    void distinguishesAnEmptyReportFromNoPermission() {
        var source = summary(0, Optional.empty());
        source.setMergeRequestEventType(GLPipelineMergeRequestEventType.DETACHED);
        source.setSha(WORK.version());
        serve(FIRST, source);
        var report = (Content) checks.open(WORK, ORIGIN, JOBS);
        assertThat(report.gap()).isEmpty();
        assertThat(report.value().fields()).containsEntry("tests", "0").containsEntry("tested", "source");
        assertThat(report.value().parts()).isEmpty();
        when(client.send(GitLabWorkRequests.TESTS, FIRST)).thenThrow(new SecurityException());
        assertThat(checks.open(WORK, ORIGIN, JOBS)).isEqualTo(Gap.REFUSED);
    }

    @Test
    void aMissingCaseAndARepeatedCursorCannotProveSuccess() {
        serve(FIRST, summary(1, Optional.empty()));
        serve(JOB, cases(JOB.jobId(), Optional.of("case")));
        serve(
                new Report(WORK.path(), WORK.iid(), JOB.build(), Optional.of("case")),
                cases(JOB.jobId(), Optional.of("case")));
        var answer = (Content) checks.open(WORK, ORIGIN, JOBS);
        assertThat(answer.gap()).contains(Gap.INCOMPLETE);
        assertThat(answer.value().parts()).isEmpty();
    }

    @Test
    void omitsUnstructuredOutputAndCredentials() {
        assertThat(GitLabChecks.message("untrusted request body")).isEmpty();
        assertThat(GitLabChecks.message("Expected password was supplied")).isEmpty();
        assertThat(GitLabChecks.message("Expected " + "1".repeat(200))).isEmpty();
    }
}
