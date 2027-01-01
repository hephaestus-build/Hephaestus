package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadPipelineDetails;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.core.codec.DecodingException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** Only summary counts and suite names cross the adapter. Test output and suite errors can contain credentials. */
public final class GitLabTestReport {
    private static final int LIMIT = 20;

    private GitLabTestReport() {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Summary(
            @Nullable Object total,
            @JsonProperty("test_suites") @Nullable Object suites) {
        @Override
        public String toString() {
            return "GitLab test report summary";
        }
    }

    static HeadPipelineDetails.@Nullable Report read(
            GitLabCalls.Access access, GitLabMergeRequestHead.Pipeline pipeline) {
        ResponseEntity<Summary> response;
        try {
            response = access.read(
                    Duration.ofSeconds(8),
                    Summary.class,
                    "/projects/{project}/pipelines/{pipeline}/test_report_summary?per_page={limit}",
                    pipeline.projectId(),
                    pipeline.id(),
                    LIMIT);
        } catch (DecodingException malformed) {
            return null;
        } catch (WebClientResponseException refusal) {
            var reply = ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now());
            if (reply instanceof ProviderReply.Forbidden || reply instanceof ProviderReply.NotFound) return null;
            throw refusal;
        }
        var body = response.getBody();
        if (body == null || !(body.suites() instanceof List<?> suites)) return null;
        String next = response.getHeaders().getFirst("X-Next-Page");
        return decode(body.total(), suites, next == null ? suites.size() == LIMIT : !next.isBlank());
    }

    static HeadPipelineDetails.@Nullable Report summary(Map<?, ?> pipeline) {
        if (!(pipeline.get("testReportSummary") instanceof Map<?, ?> summary)
                || !(summary.get("testSuites") instanceof Map<?, ?> connection)
                || !(connection.get("pageInfo") instanceof Map<?, ?> page)
                || !(page.get("hasNextPage") instanceof Boolean more)
                || !(connection.get("nodes") instanceof List<?> suites)) return null;
        return decode(summary.get("total"), suites, more);
    }

    private static HeadPipelineDetails.@Nullable Report decode(@Nullable Object total, List<?> rows, boolean partial) {
        if (!(total instanceof Map<?, ?> fields) || rows.isEmpty() || rows.size() > LIMIT) return null;
        var counts = counts(fields, false);
        if (counts == null || counts.total() == 0) return null;
        long passed = counts.passed();
        long failed = counts.failed();
        long skipped = counts.skipped();
        long errors = counts.errors();
        var suites = new ArrayList<HeadPipelineDetails.Suite>();
        for (var row : rows) {
            if (!(row instanceof Map<?, ?> suite)
                    || !(suite.get("name") instanceof String name)
                    || name.isBlank()
                    || name.length() > 200) return null;
            var numbers = counts(suite, true);
            if (numbers == null) return null;
            passed -= numbers.passed();
            failed -= numbers.failed();
            skipped -= numbers.skipped();
            errors -= numbers.errors();
            suites.add(new HeadPipelineDetails.Suite(EvidenceReader.plain(name), numbers));
        }
        if (passed < 0
                || failed < 0
                || skipped < 0
                || errors < 0
                || (!partial && passed + failed + skipped + errors != 0)) return null;
        return new HeadPipelineDetails.Report(counts, partial, suites);
    }

    private static HeadPipelineDetails.@Nullable Counts counts(Map<?, ?> fields, boolean suite) {
        String suffix = suite ? "_count" : "";
        if (fields.get("suite_error") != null
                || !(fields.get(suite ? "total_count" : "count") instanceof Integer total)
                || !(fields.get("success" + suffix) instanceof Integer passed)
                || !(fields.get("failed" + suffix) instanceof Integer failed)
                || !(fields.get("skipped" + suffix) instanceof Integer skipped)
                || !(fields.get("error" + suffix) instanceof Integer errors)
                || passed < 0
                || failed < 0
                || skipped < 0
                || errors < 0
                || (long) passed + failed + skipped + errors != total) return null;
        return new HeadPipelineDetails.Counts(total, passed, failed, skipped, errors);
    }
}
