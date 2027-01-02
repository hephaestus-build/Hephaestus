package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Server;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;

public final class GitLabWorkRequests {
    private GitLabWorkRequests() {}

    public static final Read<Receiver, Server> INSPECT = new Read<>("gitlab.inspect");
    public static final Read<Subject, Revision> REVISION = new Read<>("gitlab.revision");
    public static final Read<Diffs, List<Diff>> DIFFS = new Read<>("gitlab.diffs");

    public static final Read<String, ClientGraphQlResponse> JOB_VISIBILITY = new Read<>("gitlab.job-visibility");
    public static final Read<Report, ClientGraphQlResponse> TESTS = new Read<>("gitlab.tests");
    public static final Set<Read<?, ?>> READS =
            Set.of(INSPECT, REVISION, DIFFS, JOB_VISIBILITY, TESTS, GitLabNotes.DISCUSSIONS, GitLabNotes.AWARDS);

    /** A suite page without a build, otherwise the cases of exactly one attempt. */
    public record Report(String path, int iid, Optional<String> build, Optional<String> after) {
        public String jobId() {
            String id = build.orElseThrow();
            if (id.matches("[1-9][0-9]*")) return "gid://gitlab/CommitStatus/" + id;
            if (id.matches("gid://gitlab/(Ci::Build|CommitStatus)/[1-9][0-9]*")) return id;
            throw new IllegalArgumentException("Invalid GitLab test build");
        }
    }

    public record Subject(long project, int iid, boolean mergeRequest) {
        public Subject {
            if (project <= 0 || iid <= 0) throw new IllegalArgumentException("Invalid GitLab work");
        }

        public String path() {
            return "/projects/" + project + (mergeRequest ? "/merge_requests/" : "/issues/") + iid;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Refs(
            @JsonProperty("base_sha") @Nullable String base,
            @JsonProperty("start_sha") @Nullable String start,
            @JsonProperty("head_sha") @Nullable String head) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Revision(
            long id,
            @JsonProperty("project_id") long projectId,
            int iid,
            @Nullable String state,
            @Nullable String sha,
            @JsonSetter(nulls = Nulls.AS_EMPTY) boolean draft,
            @Nullable Boolean confidential,

            @JsonProperty("discussion_locked") @JsonSetter(nulls = Nulls.AS_EMPTY)
            boolean locked,

            @JsonProperty("updated_at") @Nullable Instant updated,
            @JsonProperty("changes_count") @Nullable String count,
            @JsonProperty("diff_refs") @Nullable Refs refs) {
        public boolean matches(Subject subject, long nativeId) {
            return nativeId == id
                    && projectId == subject.project()
                    && iid == subject.iid()
                    && (subject.mergeRequest()
                            ? !Boolean.TRUE.equals(confidential)
                            : Boolean.FALSE.equals(confidential));
        }

        public Optional<String> version(boolean mergeRequest) {
            return mergeRequest
                    ? Optional.ofNullable(sha).filter(s -> !s.isBlank())
                    : Optional.ofNullable(updated).map(Instant::toString);
        }
    }

    public record Diffs(Subject subject, int page) {
        public Diffs {
            if (!subject.mergeRequest() || page < 1) throw new IllegalArgumentException("Invalid diff page");
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Diff(
            @JsonProperty("new_path") String path,
            @JsonProperty("old_path") String oldPath,
            @Nullable String diff,
            @JsonSetter(nulls = Nulls.AS_EMPTY) boolean collapsed,

            @JsonProperty("too_large") @JsonSetter(nulls = Nulls.AS_EMPTY)
            boolean tooLarge) {
        @Override
        public String toString() {
            return "GitLab diff";
        }
    }
}
