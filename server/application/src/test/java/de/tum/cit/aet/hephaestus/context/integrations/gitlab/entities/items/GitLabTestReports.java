package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLCiJob;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLMergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLPipeline;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLPipelineMergeRequestEventType;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLTestCase;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLTestCaseConnection;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLTestCaseStatus;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLTestReportSummary;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLTestReportTotal;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLTestSuite;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLTestSuiteSummary;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLTestSuiteSummaryConnection;
import de.tum.cit.aet.hephaestus.testconfig.ScriptedGraphQlClient;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.graphql.client.ClientGraphQlResponse;

/** What GitLab answers about the head pipeline of a merge request and its tests. */
public final class GitLabTestReports {
    private GitLabTestReports() {}

    public static ClientGraphQlResponse answer(Map<String, ?> fields) {
        var response = ScriptedGraphQlClient.respond(fields).blockOptional().orElseThrow();
        when(response.isValid()).thenReturn(true);
        return response;
    }

    public static ClientGraphQlResponse report(String project, String mergeRequest, String head, GLPipeline pipeline) {
        var merge = new GLMergeRequest();
        merge.setId(mergeRequest);
        merge.setDiffHeadSha(head);
        merge.setHeadPipeline(pipeline);
        return answer(Map.of("project.id", project, "project.mergeRequest", merge));
    }

    private static GLPipeline pipeline() {
        var pipeline = new GLPipeline();
        pipeline.setId("gid://gitlab/Ci::Pipeline/99");
        pipeline.setSha("merge-sha");
        pipeline.setSource("merge_request_event");
        pipeline.setMergeRequestEventType(GLPipelineMergeRequestEventType.MERGED_RESULT);
        pipeline.setUpdatedAt(OffsetDateTime.parse("2026-03-03T00:00:00Z"));
        pipeline.setPath("/group/project/-/pipelines/99");
        return pipeline;
    }

    private static GLPageInfo page(Optional<String> cursor) {
        var page = new GLPageInfo();
        page.setHasNextPage(cursor.isPresent());
        cursor.ifPresent(page::setEndCursor);
        return page;
    }

    /** The head pipeline with the number of its failed tests. Build 88 has them. */
    public static GLPipeline summary(int failures, Optional<String> cursor) {
        var pipeline = pipeline();
        var summary = new GLTestReportSummary();
        var total = new GLTestReportTotal();
        total.setCount(failures == 0 ? 0 : 101);
        total.setFailed(failures);
        total.setError(0);
        summary.setTotal(total);
        var suites = new GLTestSuiteSummaryConnection();
        var suite = new GLTestSuiteSummary();
        suite.setFailedCount(cursor.isPresent() ? 0 : failures);
        suite.setErrorCount(0);
        suite.setBuildIds(List.of("88"));
        suites.setNodes(List.of(suite));
        suites.setPageInfo(page(cursor));
        summary.setTestSuites(suites);
        pipeline.setTestReportSummary(summary);
        return pipeline;
    }

    /** The same pipeline with one test case of this job. */
    public static GLPipeline cases(String build, Optional<String> cursor) {
        var pipeline = pipeline();
        var job = new GLCiJob();
        job.setId(build);
        job.setName("verify");
        job.setWebPath("/group/project/-/jobs/88");
        job.setRetried(false);
        pipeline.setJob(job);
        var suite = new GLTestSuite();
        var cases = new GLTestCaseConnection();
        var test = new GLTestCase();
        test.setName("rejectsDuplicate");
        test.setClassname("QueueTest");
        test.setStatus(cursor.isPresent() ? GLTestCaseStatus.success : GLTestCaseStatus.failed);
        test.setStackTrace("Expected 2 but got 3\n at a.private.Frame\nuser input");
        cases.setNodes(List.of(test));
        cases.setPageInfo(page(cursor));
        suite.setTestCases(cases);
        pipeline.setTestSuite(suite);
        return pipeline;
    }
}
