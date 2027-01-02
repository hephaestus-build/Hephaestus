package de.tum.cit.aet.hephaestus.context.integrations.github.connections;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Server;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubRequests.Conversation;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

public final class GitHubWorkRequests {
    private GitHubWorkRequests() {}

    public static final Read<Receiver, Server> INSPECT = new Read<>("github.inspect");
    public static final Read<Conversation, Revision> REVISION = new Read<>("github.revision");
    public static final Set<Read<?, ?>> READS =
            Set.of(INSPECT, REVISION, GitHubRequests.MESSAGES, GitHubRequests.THREADS);

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Ref(String sha) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Revision(
            @JsonProperty("node_id") String node,
            String state,
            @JsonProperty("updated_at") Instant updated,
            @Nullable Ref head,
            @JsonSetter(nulls = Nulls.AS_EMPTY) boolean merged,
            @JsonSetter(nulls = Nulls.AS_EMPTY) boolean draft,
            boolean locked) {
        public Optional<String> version(boolean pull) {
            if (!pull) return Optional.ofNullable(updated).map(Instant::toString);
            return Optional.ofNullable(head).map(Ref::sha).filter(sha -> !sha.isBlank());
        }
    }
}
