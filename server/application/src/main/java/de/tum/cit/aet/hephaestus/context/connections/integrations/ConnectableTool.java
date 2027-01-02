package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.util.Set;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/**
 * A tool that a workspace can connect in this version. Its folder registers it as a bean on every server, also where the
 * instance turns it off, because a stored connection then waits until the tool is on again.
 *
 * @param turnedOn whether this instance runs the tool
 * @param webhookPaths the addresses that the tool posts to: {@code /webhooks/<kind>}, or a path below it. {@code
 *     SecurityConfig} opens them without a sign-in, so the receiver behind each one checks the delivery before it stores
 *     anything
 * @param storesDataByConnection whether each stored row of the tool names its connection. The erasure of one connection
 *     then leaves the data of another. Without it, a new account waits until the data of the former one is erased
 * @param severalConnections whether a workspace can have more than one connection of the tool. An admin can then choose
 *     between them, and each stored row must name its connection
 */
@NamedInterface(name = "integrations", propagate = false)
public record ConnectableTool(
        IntegrationKind kind,
        boolean turnedOn,
        Set<String> webhookPaths,
        @Nullable ScopeWordsDTO scope,
        boolean publicRepositoryProvesAccess,
        boolean storesDataByConnection,
        boolean severalConnections) {
    public record ScopeWordsDTO(
            @NonNull String one, @NonNull String many) {}

    public ConnectableTool(IntegrationKind kind, boolean turnedOn, Set<String> webhookPaths) {
        this(kind, turnedOn, webhookPaths, null, false, false, false);
    }

    public ConnectableTool(IntegrationKind kind, boolean turnedOn, Set<String> webhookPaths, ScopeWordsDTO scope) {
        this(kind, turnedOn, webhookPaths, scope, false, false, false);
    }

    /** No declaration can open the address of another tool or a route outside {@code /webhooks/}. */
    public ConnectableTool {
        kind.requireDeclared();
        if (severalConnections && !storesDataByConnection) {
            throw new IllegalArgumentException(
                    kind + " allows several connections, but its stored rows do not name their connection");
        }
        String own = "/webhooks/" + kind.path();
        for (String path : webhookPaths) {
            if (!path.equals(own) && !path.startsWith(own + "/")) {
                throw new IllegalArgumentException(
                        kind + " declares the webhook path " + path + ", which is not " + own + " or below it");
            }
        }
        webhookPaths = Set.copyOf(webhookPaths);
    }

    /** A tool that sends no deliveries. */
    public ConnectableTool(IntegrationKind kind, boolean turnedOn) {
        this(kind, turnedOn, Set.of());
    }
}
