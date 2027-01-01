package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap.INCOMPLETE;
import static de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap.REFUSED;
import static de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap.UNAVAILABLE;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Part;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.entities.items.ProviderReadFailure;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Report;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSelection.Work;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLMergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLPipeline;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLPipelineMergeRequestEventType;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.graphql.model.GLTestCaseStatus;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.io.Serial;
import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/** Read the test report for the current merge request. A job name or exit code cannot identify a failing test. */
@Slf4j
@Component
@ConditionalOnServerRole
class GitLabChecks {
    private final ConnectionClients clients;

    GitLabChecks(@Lazy ConnectionClients clients) {
        this.clients = clients;
    }

    /** The token's own access to the report says nothing about the readers of the merge request. */
    boolean visibleToProjectReaders(Work work) {
        try {
            var response = clients.open(work.receiver()).send(GitLabWorkRequests.JOB_VISIBILITY, work.path());
            return response.isValid()
                    && response.getErrors().isEmpty()
                    && ("gid://gitlab/Project/" + work.projectId())
                            .equals(response.field("project.id").getValue())
                    && Boolean.TRUE.equals(response.field("project.publicJobs").getValue());
        } catch (RuntimeException unavailable) {
            return false;
        }
    }

    Answer open(Work work, URI origin, Optional<String> version) {
        try {
            return new Read(work, origin, clients.open(work.receiver())).report(version);
        } catch (Stop stop) {
            log.debug("Stopped reading a GitLab test report: reason={}", stop.gap);
            return stop.gap;
        } catch (RuntimeException failure) {
            // The provider may put confidential report content in an exception message.
            var site = Arrays.stream(failure.getStackTrace())
                    .filter(frame -> frame.getClassName().startsWith("de.tum.cit.aet.hephaestus."))
                    .findFirst()
                    .map(frame -> frame.getClassName() + "." + frame.getMethodName() + ":" + frame.getLineNumber())
                    .orElse("unknown");
            log.debug(
                    "Could not read the GitLab test report: error={}, site={}",
                    failure.getClass().getSimpleName(),
                    site);
            return ProviderReadFailure.gap(failure);
        }
    }

    private static final class Stop extends RuntimeException {
        @Serial
        private static final long serialVersionUID = 1L;

        final Gap gap;

        Stop(Gap gap) {
            this.gap = gap;
        }
    }

    private static final class Read {
        private final Work work;
        private final URI origin;
        private final ConnectionClient client;
        private final List<Part> parts = new ArrayList<>();
        private final Set<String> builds = new LinkedHashSet<>();
        private int pages;
        private int failures;
        private int errors;
        private boolean incomplete;

        Read(Work work, URI origin, ConnectionClient client) {
            this.work = work;
            this.origin = origin;
            this.client = client;
        }

        Answer report(Optional<String> version) {
            var first = page(Optional.empty(), Optional.empty());
            if (first == null) return UNAVAILABLE;
            String stamp = work.version() + "/" + first.getId() + "/" + first.getUpdatedAt();
            if (version.isPresent() && !version.get().equals(stamp)) return UNAVAILABLE;
            var type = first.getMergeRequestEventType();
            boolean same = work.version().equals(first.getSha());
            if (type == GLPipelineMergeRequestEventType.DETACHED && !same) return UNAVAILABLE;
            if (type == null && !same) return INCOMPLETE;
            String tested = type == null || type == GLPipelineMergeRequestEventType.DETACHED ? "source" : type.name();
            var summary = first.getTestReportSummary();
            if (summary == null || summary.getTotal() == null) return INCOMPLETE;
            var totals = summary.getTotal();
            if (totals.getCount() == null || totals.getFailed() == null || totals.getError() == null) return INCOMPLETE;
            var status = "Pipeline " + first.getId() + " " + first.getStatus() + " (" + first.getSource()
                    + ", " + first.getRef() + "). Source " + work.version() + ". Tested " + tested + " "
                    + first.getSha()
                    + ". "
                    + (totals.getCount() == 0
                            ? "No test results reported."
                            : "Tests " + totals.getCount() + ", failed " + totals.getFailed() + ", errors "
                                    + totals.getError() + ".");
            parts.add(new Part("pipeline", ItemContent.Kind.TEXT, status, link(first.getPath(), "pipelines")));
            incomplete = totals.getSuiteError() != null;
            try {
                suites(first);
                for (String build : builds) cases(first, build);
                if (failures != totals.getFailed() || errors != totals.getError()) incomplete = true;
            } catch (Stop stop) {
                if (stop.gap != INCOMPLETE) throw stop;
                incomplete = true;
            }
            return new Content(
                    new ItemContent(work.id(), stamp, parts),
                    work.writers(),
                    incomplete ? Optional.of(INCOMPLETE) : Optional.empty());
        }

        private void suites(GLPipeline first) {
            var pipeline = first;
            Set<String> seen = new HashSet<>();
            while (true) {
                var summary = pipeline.getTestReportSummary();
                if (summary == null || summary.getTestSuites() == null) throw new Stop(INCOMPLETE);
                var suites = summary.getTestSuites();
                if (suites.getNodes() == null) throw new Stop(INCOMPLETE);
                for (var suite : suites.getNodes()) {
                    if (suite == null
                            || suite.getSuiteError() != null
                            || suite.getFailedCount() == null
                            || suite.getErrorCount() == null) {
                        incomplete = true;
                        continue;
                    }
                    if (suite.getFailedCount() == 0 && suite.getErrorCount() == 0) continue;
                    var ids = suite.getBuildIds();
                    if (ids == null || ids.isEmpty() || ids.stream().anyMatch(Objects::isNull)) incomplete = true;
                    else builds.addAll(ids);
                }
                var after = next(suites.getPageInfo(), seen);
                if (after.isEmpty()) return;
                pipeline = more(first, Optional.empty(), after);
            }
        }

        private void cases(GLPipeline first, String build) {
            var after = Optional.<String>empty();
            Set<String> seen = new HashSet<>();
            int number = 0;
            do {
                var pipeline = more(first, Optional.of(build), after);
                var job = pipeline.getJob();
                var suite = pipeline.getTestSuite();
                if (job == null
                        || job.getId() == null
                        || job.getRetried() == null
                        || GitLabCalls.extractNumericId(job.getId())
                                != GitLabCalls.extractNumericId(
                                        new Report(work.path(), work.iid(), Optional.of(build), after).jobId()))
                    throw new Stop(INCOMPLETE);
                if (job.getRetried()) {
                    incomplete = true;
                    return;
                }
                if (suite == null
                        || suite.getSuiteError() != null
                        || suite.getTestCases() == null
                        || suite.getTestCases().getNodes() == null) throw new Stop(INCOMPLETE);
                var tests = suite.getTestCases();
                for (var test : tests.getNodes()) {
                    number++;
                    if (test == null || test.getStatus() == null) {
                        incomplete = true;
                        continue;
                    }
                    if (test.getStatus() != GLTestCaseStatus.failed && test.getStatus() != GLTestCaseStatus.error)
                        continue;
                    var name = safeName(test.getName());
                    if (name.isEmpty()) {
                        incomplete = true;
                        continue;
                    }
                    if (parts.size() > 100) throw new Stop(INCOMPLETE);
                    if (test.getStatus() == GLTestCaseStatus.failed) failures++;
                    else errors++;
                    String detail = "Job " + safeName(job.getName()).orElse("") + " (attempt " + job.getId()
                            + ", " + job.getStatus() + ", allowed failure " + job.getAllowFailure() + "). Test "
                            + safeName(test.getClassname())
                                    .map(value -> value + ".")
                                    .orElse("") + name.get()
                            + " " + test.getStatus()
                            + message(test.getStackTrace())
                                    .map(value -> ". " + value)
                                    .orElse("");
                    parts.add(new Part(
                            job.getId() + "/" + number, ItemContent.Kind.TEXT, detail, link(job.getWebPath(), "jobs")));
                }
                after = next(tests.getPageInfo(), seen);
            } while (after.isPresent());
        }

        private List<URI> link(@Nullable String path, String kind) {
            String prefix = "/" + work.path() + "/-/" + kind + "/";
            if (path == null
                    || !path.startsWith(prefix)
                    || !path.substring(prefix.length()).matches("[1-9][0-9]*")) return List.of();
            var link = origin.resolve(path);
            if (!Objects.equals(origin.getAuthority(), link.getAuthority())) return List.of();
            return List.of(link);
        }

        private GLPipeline more(GLPipeline first, Optional<String> build, Optional<String> after) {
            var current = page(build, after);
            if (current == null
                    || !first.getId().equals(current.getId())
                    || !first.getSha().equals(current.getSha())
                    || !first.getUpdatedAt().equals(current.getUpdatedAt())) throw new Stop(UNAVAILABLE);
            return current;
        }

        private @Nullable GLPipeline page(Optional<String> build, Optional<String> after) {
            if (++pages > 100) throw new Stop(INCOMPLETE);
            var response = client.send(GitLabWorkRequests.TESTS, new Report(work.path(), work.iid(), build, after));
            for (int i = 0; i < response.getErrors().size(); i++) {
                String type = ProviderReply.errorType(response, i);
                if ("FORBIDDEN".equalsIgnoreCase(type) || "UNAUTHORIZED".equalsIgnoreCase(type))
                    throw new Stop(REFUSED);
            }
            if (!response.isValid() || !response.getErrors().isEmpty()) throw new Stop(INCOMPLETE);
            if (!("gid://gitlab/Project/" + work.projectId())
                    .equals(response.field("project.id").getValue())) throw new Stop(REFUSED);
            var merge = response.field("project.mergeRequest").toEntity(GLMergeRequest.class);
            if (merge == null
                    || !("gid://gitlab/MergeRequest/" + work.nativeId()).equals(merge.getId())
                    || !work.version().equals(merge.getDiffHeadSha())) throw new Stop(UNAVAILABLE);
            var pipeline = merge.getHeadPipeline();
            if (pipeline != null
                    && (pipeline.getId() == null
                            || pipeline.getUpdatedAt() == null
                            || pipeline.getSha() == null
                            || pipeline.getSha().isBlank())) throw new Stop(INCOMPLETE);
            return pipeline;
        }

        private static Optional<String> next(@Nullable GLPageInfo page, Set<String> seen) {
            if (page == null) throw new Stop(INCOMPLETE);
            if (!page.getHasNextPage()) return Optional.empty();
            var cursor = page.getEndCursor();
            if (cursor == null || cursor.isBlank() || !seen.add(cursor)) throw new Stop(INCOMPLETE);
            return Optional.of(cursor);
        }
    }

    private static final Pattern NAME = Pattern.compile("[\\p{L}0-9_.$() /-]{1,140}");
    private static final Pattern SENSITIVE =
            Pattern.compile("(?i)password|secret|token|bearer|private.key|glpat-|gh[pousr]_|[a-z0-9_/-]{40,}");
    private static final Pattern ASSERTION = Pattern.compile(
            "(?i)(?:[a-z.]+(?:error|exception|failure)[: ]+)?(?:expected|assert|timeout|timed out|failed|missing)\\b[\\p{L}0-9 .,<>():_!?-]{0,150}");

    private static Optional<String> safeName(@Nullable String value) {
        return Optional.ofNullable(value)
                .filter(name -> NAME.matcher(name).matches()
                        && !name.isBlank()
                        && !SENSITIVE.matcher(name).find());
    }

    static Optional<String> message(@Nullable String stackTrace) {
        if (stackTrace == null) return Optional.empty();
        var line = stackTrace.lines().findFirst().orElse("").strip();
        return ASSERTION.matcher(line).matches() && !SENSITIVE.matcher(line).find()
                ? Optional.of(line)
                : Optional.empty();
    }
}
