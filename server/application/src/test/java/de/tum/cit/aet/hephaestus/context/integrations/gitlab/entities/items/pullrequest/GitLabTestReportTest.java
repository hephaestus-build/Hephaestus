package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadPipelineDetails;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.client.GitLabCallsFixture;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.ClientResponse;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

class GitLabTestReportTest extends BaseUnitTest {
    private static final String HEAD = "c".repeat(40);
    private static final GitLabMergeRequestHead.Pipeline RUN =
            new GitLabMergeRequestHead.Pipeline(31, 42, HEAD, "failed", null, null);
    private static final String MR = """
        {"id":99,"iid":18,"project_id":42,"sha":"%1$s",
        "head_pipeline":{"id":31,"project_id":42,"sha":"%1$s","status":"failed"}}
        """.formatted(HEAD);
    private static final String SUMMARY = """
        {"total":{"count":5,"success":2,"failed":1,"skipped":1,"error":1,"suite_error":null},
        "test_suites":[{"name":"unit","total_count":5,"success_count":2,"failed_count":1,"skipped_count":1,
        "error_count":1,"suite_error":null,"test_cases":[{"system_output":"private-output"}]}]}
        """;
    private final List<String> paths = new ArrayList<>();

    private GitLabCalls.Access answers(ClientResponse... responses) {
        var queue = new ArrayDeque<>(List.of(responses));
        return GitLabCallsFixture.answeredBy(1, "https://gitlab.example.test", "fixture", call -> {
                    paths.add(call.url().toString());
                    return Mono.just(queue.removeFirst());
                })
                .ofWorkspace(1);
    }

    private static ClientResponse ok(String body) {
        return ClientResponse.create(HttpStatus.OK)
                .header(HttpHeaders.CONTENT_TYPE, "application/json")
                .body(body)
                .build();
    }

    @Test
    void shouldDiscardTheSummaryIfAnotherPipelineOnTheSameCommitWonDuringTheRead() {
        var access = answers(ok("[]"), ok(SUMMARY), ok(MR.replace("\"id\":31", "\"id\":32")));
        assertThat(GitLabHeadPipeline.current(access, "group/demo", 99, 18, RUN))
                .isNull();
        assertThat(paths)
                .containsExactly(
                        "https://gitlab.example.test/api/v4/projects/42/pipelines/31/jobs?per_page=20",
                        "https://gitlab.example.test/api/v4/projects/42/pipelines/31/test_report_summary?per_page=20",
                        "https://gitlab.example.test/api/v4/projects/42/merge_requests/18");
    }

    @Test
    void shouldStoreOnlyTheSummaryAndReadRowsFromBeforeReports() {
        var access = answers(ok("[]"), ok(SUMMARY), ok(MR));
        var selected = Objects.requireNonNull(GitLabHeadPipeline.current(access, "group/demo", 99, 18, RUN));
        var details = Objects.requireNonNull(selected.details());
        var report = Objects.requireNonNull(details.testReport());
        assertThat(report.counts()).isEqualTo(new HeadPipelineDetails.Counts(5, 2, 1, 1, 1));
        assertThat(report.suites()).containsExactly(new HeadPipelineDetails.Suite("unit", report.counts()));
        var mapper = JsonMapper.builder().build();
        var stored = mapper.writeValueAsString(details);
        assertThat(stored).doesNotContain("private-output", "test_cases");
        assertThat(mapper.readValue(stored, HeadPipelineDetails.class)).isEqualTo(details);
        var previous = mapper.readValue("""
                {"sha":"%s","path":"/group/demo/-/pipelines/31","jobs":[],"complete":true}
                """.formatted(HEAD), HeadPipelineDetails.class);
        assertThat(previous.testReport()).isNull();
    }

    @Test
    void shouldKeepJobsWhenTheReportIsUnavailableAndPropagateThrottling() {
        for (var status : List.of(HttpStatus.FORBIDDEN, HttpStatus.NOT_FOUND)) {
            var access = answers(ok("[]"), ClientResponse.create(status).build(), ok(MR));
            var selected = Objects.requireNonNull(GitLabHeadPipeline.current(access, "group/demo", 99, 18, RUN));
            assertThat(Objects.requireNonNull(selected.details()).testReport()).isNull();
        }
        var limited = answers(
                ok("[]"),
                ClientResponse.create(HttpStatus.FORBIDDEN)
                        .header(HttpHeaders.RETRY_AFTER, "120")
                        .build());
        assertThatThrownBy(() -> GitLabHeadPipeline.current(limited, "group/demo", 99, 18, RUN))
                .isInstanceOf(ProviderReply.ThrottleException.class);
    }

    @Test
    void shouldRejectMissingContradictoryOrUnboundedResults() {
        for (var body : List.of(
                "{}",
                SUMMARY.replace("\"count\":5", "\"count\":6"),
                SUMMARY.replace("\"failed_count\":1", "\"failed_count\":-1"),
                SUMMARY.replace("\"success_count\":2", "\"success_count\":2.5"),
                SUMMARY.replace("\"unit\"", "\"" + "x".repeat(201) + "\""),
                SUMMARY.replace("\"suite_error\":null", "\"suite_error\":\"private-error\""))) {
            assertThat(GitLabTestReport.read(answers(ok(body)), RUN)).isNull();
        }
    }
}
