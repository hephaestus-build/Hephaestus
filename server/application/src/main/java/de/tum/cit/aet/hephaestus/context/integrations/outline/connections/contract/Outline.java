package de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract;

import de.tum.cit.aet.hephaestus.context.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.context.connections.contract.Event;
import de.tum.cit.aet.hephaestus.context.connections.contract.RateLimitSnapshot;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Stored sources remain visible when the operator disables calls to Outline. */
public interface Outline {
    List<Server> active(long workspaceId);

    Optional<Server> recorded(long workspaceId, long connectionId);

    List<Server> at(Set<Long> serverIds);

    record Server(
            Connection connection,
            boolean active,
            @Nullable String serverUrl,
            @Nullable String origin,
            @Nullable RateLimitSnapshot limit,
            @Nullable Long serverId) {
        public long workspaceId() {
            return connection.workspaceId();
        }

        public long connectionId() {
            return connection.connectionId();
        }

        public @Nullable String teamId() {
            return connection.providerAccountId();
        }

        public String providerTeamId() {
            return Objects.requireNonNullElse(teamId(), "");
        }
    }

    Optional<Access> access(long workspaceId, long connectionId);

    boolean accepts(Access access, Check check);

    enum Check {
        CURRENT,
        READABLE_KEY
    }

    /** Only the adapter can resolve the proof. A dated removal needs no key. */
    Delivery delivery(Event.Connection proof);

    sealed interface Delivery permits Access, Removal {
        Connection source();
    }

    record Access(Connection.Grant grant, String teamId, String serverUrl, long serverId) implements Delivery {
        @Override
        public Connection source() {
            return grant.connection();
        }

        public long workspaceId() {
            return source().workspaceId();
        }

        public long connectionId() {
            return source().connectionId();
        }
    }

    record Removal(
            Connection source,
            Resource type,
            String id,
            @Nullable Instant at) implements Delivery {}

    enum Resource {
        DOCUMENT("document"),
        COLLECTION("collection");
        private final String name;

        Resource(String name) {
            this.name = name;
        }

        public String key(String id) {
            return name + ":" + id;
        }

        public static Optional<Resource> of(String event) {
            for (Resource type : values()) if (event.startsWith(type.name + "s.")) return Optional.of(type);
            return Optional.empty();
        }

        public static boolean reportsDeletion(String event) {
            return deletesDocument(event) || "collections.delete".equals(event);
        }

        public static boolean deletesDocument(String event) {
            return event.equals("documents.delete") || event.equals("documents.permanent_delete");
        }
    }
}
