package de.tum.cit.aet.hephaestus.testconfig;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.integrations.figma.declaration.FigmaManifest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubManifest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabManifest;
import de.tum.cit.aet.hephaestus.context.integrations.outline.declaration.OutlineManifest;
import de.tum.cit.aet.hephaestus.context.integrations.slack.declaration.SlackManifest;
import java.util.List;

/** The manifest of every tool, for a test without the application. */
public final class ToolManifests {
    private ToolManifests() {}

    public static IntegrationManifestRegistry all() {
        return new IntegrationManifestRegistry(List.of(
                new GitHubManifest(),
                new GitLabManifest(),
                new OutlineManifest(),
                new SlackManifest(mock()),
                new FigmaManifest()));
    }
}
