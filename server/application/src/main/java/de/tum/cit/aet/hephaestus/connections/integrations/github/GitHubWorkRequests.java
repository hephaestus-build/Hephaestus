package de.tum.cit.aet.hephaestus.connections.integrations.github;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import de.tum.cit.aet.hephaestus.connections.integrations.Integration.Server;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRequests.Conversation;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.client.ClientGraphQlResponse;

public final class GitHubWorkRequests {
    private GitHubWorkRequests() {}

    public static final Read<Receiver, Server> INSPECT = new Read<>("github.inspect");
    public static final Read<Conversation, Revision> REVISION = new Read<>("github.revision");
    public static final Read<Files, List<File>> FILES = new Read<>("github.files");
    public static final Read<SyncRun.FullPageRequest, SyncRun.Page<ClientGraphQlResponse>> PULLS =
            new Read<>("github.pullRequests");

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Ref(String sha) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Revision(
            @JsonProperty("node_id") String node,
            String state,
            @JsonProperty("updated_at") Instant updated,
            @Nullable Ref head,
            @Nullable Ref base,
            @JsonProperty("changed_files") @Nullable Integer files,
            boolean merged,
            boolean draft,
            boolean locked) {
        public Optional<String> version(boolean pull) {
            if (!pull) return Optional.ofNullable(updated).map(Instant::toString);
            return Optional.ofNullable(head).map(Ref::sha).filter(sha -> !sha.isBlank());
        }
    }

    public record Files(Conversation pull, int page) {
        public Files {
            if (!pull.review() || page < 1 || page > 30) throw new IllegalArgumentException();
        }
    }

    // Only the REST files endpoint includes the unified patch.
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record File(String filename, String status, @Nullable String patch, int additions, int deletions) {
        @Override
        public String toString() {
            return "GitHub file";
        }
    }
}
