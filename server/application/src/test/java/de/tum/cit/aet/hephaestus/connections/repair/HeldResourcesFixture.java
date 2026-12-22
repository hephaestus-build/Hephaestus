package de.tum.cit.aet.hephaestus.connections.repair;

import de.tum.cit.aet.hephaestus.connections.figma.FigmaHeldResources;
import de.tum.cit.aet.hephaestus.connections.outline.OutlineHeldResources;
import de.tum.cit.aet.hephaestus.connections.scm.github.connect.GitHubHeldResources;
import de.tum.cit.aet.hephaestus.connections.scm.gitlab.GitLabHeldResources;
import de.tum.cit.aet.hephaestus.connections.slack.SlackHeldResources;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import java.util.List;

/** The answer of each kind, for a test that builds {@link ProviderResourceRepairs} itself. */
final class HeldResourcesFixture {
    private HeldResourcesFixture() {}

    static List<HeldResources> ofEachKind(PublicApiUrls urls) {
        return List.of(
                new GitHubHeldResources(),
                new GitLabHeldResources(),
                new OutlineHeldResources(urls),
                new SlackHeldResources(),
                new FigmaHeldResources());
    }
}
