package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection.ReportedProblem;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** The connections that can grant access to a source in one workspace. */
public interface ConnectionSources {
    List<SourceConnectionRow> findActiveOrNamed(long workspaceId, @Nullable Long connectionId);

    static <T> Optional<T> unique(List<T> matches) {
        return matches.size() == 1 ? Optional.of(matches.getFirst()) : Optional.empty();
    }

    record SourceConnectionRow(
            long id,
            IntegrationKind kind,
            ConnectionState state,
            long lifecycleGeneration,
            long credentialsGeneration,
            long version,
            ConnectionConfig config,
            @Nullable String providerAccountId,
            Connection.@Nullable Root root,
            @Nullable Instant activatedAt,
            @Nullable Instant rotationFailedAt,
            Map<ConnectionProblemType, ReportedProblem> reported,
            @Nullable Instant pausedAt,
            @Nullable Long serverId,
            boolean setsRoles) {}
}
