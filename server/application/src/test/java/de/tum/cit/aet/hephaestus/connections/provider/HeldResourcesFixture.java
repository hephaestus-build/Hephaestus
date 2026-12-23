package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionResources;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhooks;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.provider.github.connection.GitHubHeldResources;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection.GitLabHeldResources;
import de.tum.cit.aet.hephaestus.connections.provider.outline.connection.OutlineHeldResources;
import de.tum.cit.aet.hephaestus.connections.provider.slack.connection.SlackHeldResources;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import java.util.List;

/** The answer of each kind that can have a connection, for a test that builds {@link ConnectionResources} itself. */
public final class HeldResourcesFixture {
    private static final PublicApiUrls URLS = new PublicApiUrls(AuthPropertiesFixture.defaults());

    private HeldResourcesFixture() {}

    public static List<HeldResources> ofEachKind(PublicApiUrls urls) {
        return List.of(
                new GitHubHeldResources(),
                new GitLabHeldResources(),
                new OutlineHeldResources(urls),
                new SlackHeldResources());
    }

    public static ConnectionResources resources(
            ConnectionRepository connections, ConnectionWebhooks webhooks, CredentialReader credentials) {
        return resources(connections, webhooks, credentials, ofEachKind(URLS));
    }

    /** {@code held} can lack the answer of a kind. The settings always name all of {@link #ofEachKind}. */
    public static ConnectionResources resources(
            ConnectionRepository connections,
            ConnectionWebhooks webhooks,
            CredentialReader credentials,
            List<HeldResources> held) {
        var connectable = ofEachKind(URLS).stream()
                .map(answers -> new ConnectionSettingsType(
                        answers.kind(), answers.kind().name(), ConnectionConfig.class))
                .toList();
        return new ConnectionResources(connections, webhooks, credentials, connectable, held);
    }
}
