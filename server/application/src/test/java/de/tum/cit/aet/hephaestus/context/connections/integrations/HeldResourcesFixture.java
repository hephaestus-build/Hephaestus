package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaHeldResources;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubHeldResources;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabHeldResources;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineHeldResources;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.connection.SlackHeldResources;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import java.util.List;

/** The answer of each kind that can have a connection, for a test that builds their users itself. */
public final class HeldResourcesFixture {
    private HeldResourcesFixture() {}

    public static List<HeldResources> ofEachKind(PublicApiUrls urls) {
        return List.of(
                new FigmaHeldResources(),
                new GitHubHeldResources(),
                new GitLabHeldResources(),
                new OutlineHeldResources(urls),
                new SlackHeldResources());
    }
}
