package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.planning;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Duration;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Reads one view of a project from GitHub. No copy of a view is stored. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class GitHubPlanningViews {
    private final GitHubCalls calls;
    private final SourceWrites writes;

    public record View(
            String id, String name, String layout, @Nullable String filter) {}

    public Optional<View> view(long workspace, long connection, String project, int number) {
        var grant = writes.find(workspace, IntegrationKind.GITHUB, connection)
                .orElseThrow(() -> new ConnectionEndedException(workspace));
        var client = calls.ofWorkspace(workspace, grant.connection()).graphQl(Duration.ofSeconds(30));
        return new GitHubPlanningQueries(client, null, null).view(project, number);
    }
}
