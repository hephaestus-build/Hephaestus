package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.sessions.auth.AuthPropertiesFixture;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionSettingsType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.HeldResources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.HeldResourcesFixture;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import java.util.List;

/** The real {@link ConnectionResources} without its beans. */
public final class ConnectionResourcesFixture {
    private static final PublicApiUrls URLS = new PublicApiUrls(AuthPropertiesFixture.defaults());

    private ConnectionResourcesFixture() {}

    /** {@code held} can lack the answer of a kind. The settings always name every kind that can have a connection. */
    public static ConnectionResources resources(List<HeldResources> held) {
        return resources(
                mock(ConnectionRepository.class), mock(ConnectionWebhooks.class), mock(CredentialReader.class), held);
    }

    static ConnectionResources resources(
            ConnectionRepository connections, ConnectionWebhooks webhooks, CredentialReader credentials) {
        return resources(connections, webhooks, credentials, HeldResourcesFixture.ofEachKind(URLS));
    }

    static ConnectionResources resources(
            ConnectionRepository connections,
            ConnectionWebhooks webhooks,
            CredentialReader credentials,
            List<HeldResources> held) {
        var connectable = HeldResourcesFixture.ofEachKind(URLS).stream()
                .map(answers -> new ConnectionSettingsType(
                        answers.kind(), answers.kind().name(), ConnectionConfig.class))
                .toList();
        return new ConnectionResources(connections, webhooks, credentials, connectable, held);
    }
}
