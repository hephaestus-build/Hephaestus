package de.tum.cit.aet.hephaestus.connections.integrations;

import de.tum.cit.aet.hephaestus.connections.integrations.figma.connection.FigmaHeldResources;
import de.tum.cit.aet.hephaestus.connections.integrations.github.connection.GitHubHeldResources;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.connection.GitLabHeldResources;
import de.tum.cit.aet.hephaestus.connections.integrations.outline.connection.OutlineHeldResources;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.connection.SlackHeldResources;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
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
