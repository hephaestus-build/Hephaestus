package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.ScmDiffVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.GitLabReviewDecisions;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission.ProjectRead;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.core.ParameterizedTypeReference;
import tools.jackson.databind.JsonNode;

/** Live capture for one admitted merge request. Child permissions are separate from repository readership. */
public final class GitLabMergeRequestFacts {
    private static final Duration TIMEOUT = Duration.ofSeconds(8);
    private static final String REQUEST = "/projects/{project}/merge_requests/{iid}";
    private static final int LIMIT = 50;

    public record Request(
            long readerId,
            SourceUsePurpose purpose,
            ItemRef item,
            ItemVersion version,
            ProjectRead project,
            long mergeRequestId,
            int iid) {
        public Request {
            var connection = project.connection();
            if (readerId <= 0
                    || mergeRequestId <= 0
                    || iid <= 0
                    || project.nativeId() <= 0
                    || !item.kind().isChange()
                    || item.workspaceId() != connection.workspaceId()
                    || !Long.valueOf(connection.connectionId()).equals(item.connectionId())
                    || !IntegrationKind.GITLAB.name().equals(item.sourceTool())
                    || !IntegrationKind.GITLAB.equals(connection.fencingToken().kind())
                    || ScmVersion.parse(version)
                            .filter(parsed -> parsed.reviewCommit() == null)
                            .isEmpty())
                throw new IllegalArgumentException("Invalid GitLab merge request origin or revision");
        }
    }

    /** The caller must recheck the exact item, occurrence, person and child grant before releasing a result. */
    public interface Permission {
        boolean current(Request request);

        boolean pipeline(Request request, long pipelineId);

        boolean approver(Request request, long authorId);

        boolean closingIssue(Request request, long nativeId, int iid);

        boolean decision(Request request, long noteId, long authorId);

        boolean discussion(Request request, String discussionId, long noteId, long authorId);
    }

    private final Request request;
    private final Permission permission;
    private final GitLabCalls.Access access;

    public GitLabMergeRequestFacts(GitLabCalls calls, Request request, Permission permission) {
        this.request = request;
        this.permission = permission;
        if (!permission.current(request)) throw new IllegalStateException("GitLab merge request unavailable");
        var connection = request.project().connection();
        access = calls.ofWorkspace(request.item().workspaceId(), connection.fencingToken());
        if (!ScmOrigin.same(connection.serverUrl(), access.serverUrl()))
            throw new IllegalStateException("GitLab origin changed");
    }

    private long projectId() {
        return request.project().nativeId();
    }

    private Optional<GitLabMergeRequestHead> head() {
        if (!permission.current(request)) return Optional.empty();
        var version = ScmVersion.parse(request.version()).orElseThrow();
        return GitLabMergeRequestHead.read(access, projectId(), request.mergeRequestId(), request.iid())
                .filter(row -> version.head().equals(row.sha())
                        && row.diffRefs() != null
                        && version.head().equals(row.diffRefs().head())
                        && version.base().equals(row.diffRefs().base()));
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Job(
            long id,
            String name,
            String stage,
            String status,
            @JsonProperty("started_at") @Nullable Instant startedAt,
            @JsonProperty("finished_at") @Nullable Instant finishedAt,
            PipelineRef pipeline) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PipelineRef(
            long id, @JsonProperty("project_id") long projectId, String sha) {}

    public record Jobs(GitLabMergeRequestHead.Pipeline pipeline, List<Job> jobs, boolean truncated) {}

    /** A retry gets its own job ID. No trace, variable, artifact, or log route is read. */
    public Optional<Jobs> jobs() {
        String commit = ScmVersion.reviewedHead(request.version());
        var pipeline = head().flatMap(row -> row.pipelineFor(commit)).orElse(null);
        if (pipeline == null || !permission.pipeline(request, pipeline.id())) return Optional.empty();
        var jobs = readJobs(access, pipeline, true);
        if (jobs.isEmpty()
                || !permission.pipeline(request, pipeline.id())
                || head().flatMap(row -> row.pipelineFor(commit))
                        .filter(pipeline::equals)
                        .isEmpty()
                || !permission.current(request)) return Optional.empty();
        return jobs;
    }

    static Optional<Jobs> readJobs(
            GitLabCalls.Access access, GitLabMergeRequestHead.Pipeline pipeline, boolean includeRetried) {
        int limit = includeRetried ? LIMIT : 20;
        var response = access.<List<@Nullable Job>>read(
                TIMEOUT,
                new ParameterizedTypeReference<>() {},
                includeRetried
                        ? "/projects/{project}/pipelines/{pipeline}/jobs?include_retried=true&per_page={limit}"
                        : "/projects/{project}/pipelines/{pipeline}/jobs?per_page={limit}",
                pipeline.projectId(),
                pipeline.id(),
                limit);
        var rows = response.getBody();
        if (rows == null || rows.size() > limit) return Optional.empty();
        String next = response.getHeaders().getFirst("X-Next-Page");
        boolean truncated = rows.size() == limit || (next != null && !next.isBlank());
        return checkedJobs(pipeline, rows).map(jobs -> new Jobs(pipeline, jobs, truncated));
    }

    static Optional<List<Job>> checkedJobs(GitLabMergeRequestHead.Pipeline pipeline, List<@Nullable Job> rows) {
        var ids = new HashSet<Long>();
        List<Job> result = new ArrayList<>();
        for (var job : rows) {
            if (job == null
                    || job.id() <= 0
                    || !ids.add(job.id())
                    || job.pipeline() == null
                    || pipeline.id() != job.pipeline().id()
                    || pipeline.projectId() != job.pipeline().projectId()
                    || !pipeline.sha().equals(job.pipeline().sha())
                    || !label(job.name())
                    || !label(job.stage())
                    || !label(job.status())) return Optional.empty();
            result.add(job);
        }
        return Optional.of(List.copyOf(result));
    }

    private static boolean label(@Nullable String value) {
        return value != null
                && !value.isBlank()
                && value.length() <= 255
                && value.chars().noneMatch(Character::isISOControl);
    }

    public record Approval(long authorId, @Nullable Instant approvedAt) {}

    /** A standing row can have an explicit date, but the list does not identify an approved commit. */
    public Optional<List<Approval>> approvals() {
        if (head().isEmpty()) return Optional.empty();
        var snapshot = access.read(
                        TIMEOUT,
                        GitLabApprovalClient.Snapshot.class,
                        REQUEST + "/approvals",
                        projectId(),
                        request.iid())
                .getBody();
        if (snapshot == null
                || snapshot.id() == null
                || snapshot.id() != request.mergeRequestId()
                || snapshot.iid() == null
                || snapshot.iid() != request.iid()
                || snapshot.projectId() == null
                || snapshot.projectId() != projectId()
                || snapshot.approvedBy() == null
                || snapshot.approvedBy().size() > LIMIT
                || !permission.current(request)) return Optional.empty();
        List<Approval> result = new ArrayList<>();
        var ids = new HashSet<Long>();
        for (var row : snapshot.approvedBy()) {
            if (row == null || row.user() == null || row.user().id() == null) return Optional.empty();
            long id = row.user().id();
            if (id <= 0 || !ids.add(id)) return Optional.empty();
            if (permission.approver(request, id)) result.add(new Approval(id, row.approvedAt()));
        }
        return Optional.of(List.copyOf(result));
    }

    /** Check one previously admitted target. A mention, a peer project and a recycled IID prove no link. */
    public boolean closes(long nativeId, int iid) {
        if (nativeId <= 0 || iid <= 0 || !permission.closingIssue(request, nativeId, iid) || head().isEmpty())
            return false;
        var issues = access.<List<GitLabClosingIssueClient.@Nullable IssueRef>>read(
                        TIMEOUT,
                        new ParameterizedTypeReference<>() {},
                        REQUEST + "/closes_issues?per_page={limit}",
                        projectId(),
                        request.iid(),
                        LIMIT)
                .getBody();
        return issues != null
                && issues.size() <= LIMIT
                && permission.current(request)
                && permission.closingIssue(request, nativeId, iid)
                && issues.stream()
                        .anyMatch(row -> row != null
                                && row.projectId() == projectId()
                                && row.id() == nativeId
                                && row.iid() == iid);
    }

    public enum Decision {
        APPROVAL_NOTE,
        WITHDRAWAL_NOTE,
        CHANGES_REQUESTED_NOTE
    }

    public record DecisionNote(long id, long authorId, Decision decision, Instant writtenAt) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Author(long id) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Note(
            long id,
            @Nullable Boolean system,
            @Nullable Author author,
            @Nullable String body,
            @JsonProperty("created_at") @Nullable Instant createdAt,
            @JsonProperty("noteable_id") long mergeRequestId,
            @JsonProperty("noteable_type") @Nullable String type,
            @Nullable Position position,
            @Nullable Boolean resolvable,
            @Nullable Boolean resolved) {
        boolean belongsTo(long expected) {
            return id > 0
                    && mergeRequestId == expected
                    && "MergeRequest".equals(type)
                    && author != null
                    && author.id() > 0
                    && createdAt != null;
        }

        Optional<DecisionNote> decision(long expected) {
            if (!belongsTo(expected)
                    || !Boolean.TRUE.equals(system)
                    || body == null
                    || author == null
                    || createdAt == null) return Optional.empty();
            Decision kind = switch (body.strip()) {
                case GitLabReviewDecisions.APPROVED -> Decision.APPROVAL_NOTE;
                case GitLabReviewDecisions.UNAPPROVED -> Decision.WITHDRAWAL_NOTE;
                case GitLabReviewDecisions.REQUESTED_CHANGES -> Decision.CHANGES_REQUESTED_NOTE;
                default -> null;
            };
            return kind == null ? Optional.empty() : Optional.of(new DecisionNote(id, author.id(), kind, createdAt));
        }
    }

    /** These times date the system notes. Neither the approval act nor its original SHA is attested here. */
    public Optional<List<DecisionNote>> recentDecisionNotes() {
        if (head().isEmpty()) return Optional.empty();
        var notes = access.<List<@Nullable Note>>read(
                        TIMEOUT,
                        new ParameterizedTypeReference<>() {},
                        REQUEST + "/notes?order_by=created_at&sort=desc&per_page={limit}",
                        projectId(),
                        request.iid(),
                        LIMIT)
                .getBody();
        if (notes == null || notes.size() > LIMIT || !permission.current(request)) return Optional.empty();
        List<DecisionNote> result = new ArrayList<>();
        var ids = new HashSet<Long>();
        for (var note : notes) {
            if (note == null || !ids.add(note.id())) return Optional.empty();
            note.decision(request.mergeRequestId())
                    .filter(row -> permission.decision(request, row.id(), row.authorId()))
                    .ifPresent(result::add);
        }
        return Optional.of(List.copyOf(result));
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Position(
            @JsonProperty("base_sha") @Nullable String base,
            @JsonProperty("start_sha") @Nullable String start,
            @JsonProperty("head_sha") @Nullable String head,
            @JsonProperty("old_path") @Nullable String oldPath,
            @JsonProperty("new_path") @Nullable String newPath,
            @JsonProperty("old_line") @Nullable Integer oldLine,
            @JsonProperty("new_line") @Nullable Integer newLine,
            @JsonProperty("position_type") @Nullable String type,
            @JsonProperty("line_range") @Nullable JsonNode range) {
        Optional<Placement> on(ScmDiffVersion version) {
            if (!"text".equals(type)
                    || (range != null && !range.isNull())
                    || version.id() <= 0
                    || !version.base().equals(base)
                    || !version.head().equals(head)
                    || !version.start().equals(start)
                    || (oldLine == null) == (newLine == null)) return Optional.empty();
            String path = newLine == null ? oldPath : newPath;
            Integer line = newLine == null ? oldLine : newLine;
            if (line == null
                    || line <= 0
                    || path == null
                    || path.isBlank()
                    || path.startsWith("/")
                    || path.contains("\\")
                    || path.length() > 1024
                    || path.chars().anyMatch(Character::isISOControl)) return Optional.empty();
            for (String part : path.split("/", -1))
                if (part.isEmpty() || part.equals(".") || part.equals("..")) return Optional.empty();
            return Optional.of(
                    new Placement(version, path, line, newLine == null ? CitationSide.OLD : CitationSide.NEW));
        }
    }

    public record Placement(ScmDiffVersion version, String path, int line, CitationSide side) {}

    public record Reply(
            long noteId,
            long authorId,
            Instant writtenAt,
            @Nullable Boolean resolved) {}

    public record Discussion(Placement placement, List<Reply> laterReplies) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record ThreadRead(String id, List<@Nullable Note> notes) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record VersionEntry(
            long id,
            @JsonProperty("base_commit_sha") @Nullable String base,
            @JsonProperty("start_commit_sha") @Nullable String start,
            @JsonProperty("head_commit_sha") @Nullable String head) {}

    /** Only later replies in the cited discussion. Chronology alone says nothing about whether a finding was fixed. */
    public Optional<Discussion> discussion(String id, long noteId, ScmDiffVersion reviewed, Instant resultAt) {
        if (!id.matches("[0-9a-f]{40,64}")
                || noteId <= 0
                || reviewed.id() <= 0
                || !reviewed.start().matches("[0-9a-f]{40}|[0-9a-f]{64}")) return Optional.empty();
        var current = head().orElse(null);
        if (current == null
                || current.diffRefs() == null
                || !reviewed.base().equals(current.diffRefs().base())
                || !reviewed.head().equals(current.diffRefs().head())
                || !reviewed.start().equals(current.diffRefs().start())) return Optional.empty();
        var versions = access.<List<@Nullable VersionEntry>>read(
                        TIMEOUT,
                        new ParameterizedTypeReference<>() {},
                        REQUEST + "/versions?per_page={limit}",
                        projectId(),
                        request.iid(),
                        LIMIT)
                .getBody();
        if (versions == null || versions.isEmpty() || versions.size() > LIMIT) return Optional.empty();
        var latest = versions.getFirst();
        if (latest == null
                || latest.id() != reviewed.id()
                || !reviewed.head().equals(latest.head())
                || !reviewed.base().equals(latest.base())
                || !reviewed.start().equals(latest.start())
                || !permission.current(request)) return Optional.empty();
        var thread = access.read(
                        TIMEOUT,
                        ThreadRead.class,
                        REQUEST + "/discussions/{discussion}",
                        projectId(),
                        request.iid(),
                        id)
                .getBody();
        if (thread == null
                || !id.equals(thread.id())
                || thread.notes() == null
                || thread.notes().size() > LIMIT
                || !permission.current(request)) return Optional.empty();
        Placement placement = null;
        List<Reply> replies = new ArrayList<>();
        var seen = new HashSet<Long>();
        for (var note : thread.notes()) {
            if (note == null || !seen.add(note.id())) return Optional.empty();
            if (!Boolean.FALSE.equals(note.system())
                    || !note.belongsTo(request.mergeRequestId())
                    || note.author() == null
                    || note.createdAt() == null
                    || !permission.discussion(
                            request, id, note.id(), note.author().id())) continue;
            if (note.id() == noteId
                    && note.position() != null
                    && !note.createdAt().isAfter(resultAt))
                placement = note.position().on(reviewed).orElse(null);
            if (note.createdAt().isAfter(resultAt))
                replies.add(new Reply(
                        note.id(),
                        note.author().id(),
                        note.createdAt(),
                        Boolean.TRUE.equals(note.resolvable()) ? note.resolved() : null));
        }
        return placement == null ? Optional.empty() : Optional.of(new Discussion(placement, List.copyOf(replies)));
    }
}
