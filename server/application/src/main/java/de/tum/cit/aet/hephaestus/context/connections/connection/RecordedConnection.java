package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.platform.egress.provider.SourceControlContract;
import de.tum.cit.aet.hephaestus.platform.security.ServerAddress;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * What stays known of a GitHub or GitLab connection in any state. It never holds a credential, and it authorizes no
 * request: it has no {@link ConnectionFencingToken}.
 *
 * @param serverUrl         the server as the connection stores it
 * @param providerAccountId the account at the provider that the connection stands for
 */
@SourceControlContract
@NamedInterface(name = "connection", propagate = false)
public record RecordedConnection(
        long connectionId,
        IntegrationKind kind,
        ConnectionState state,
        AuthMode authMode,
        String serverUrl,
        @Nullable String providerAccountId) {
    /** Whether the connection read from the server at {@code url}. False when either names no comparable server. */
    public boolean isAt(@Nullable String url) {
        return ServerAddress.same(serverUrl, url);
    }
}
