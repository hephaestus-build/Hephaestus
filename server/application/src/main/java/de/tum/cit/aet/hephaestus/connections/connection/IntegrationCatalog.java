package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.Connections;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.connections.integrations.ConnectionSettingsType;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The tools that a workspace can connect in this version, from what each tool's folder registers. */
@Component
public class IntegrationCatalog implements Connections {
    private final Map<IntegrationKind, ConnectableTool> connectable;
    private final Set<IntegrationKind> readable;

    public IntegrationCatalog(List<ConnectableTool> tools, List<ConnectionSettingsType> settings) {
        readable = settings.stream().map(ConnectionSettingsType::kind).collect(Collectors.toUnmodifiableSet());
        connectable = tools.stream()
                .collect(Collectors.toUnmodifiableMap(ConnectableTool::kind, tool -> tool, (first, second) -> {
                    throw new IllegalStateException("Two connectable tools of one kind: " + tools);
                }));
        for (var tool : tools) {
            if (!readable.contains(tool.kind()))
                throw new IllegalStateException(tool.kind() + " has no ConnectionSettingsType");
        }
        for (var type : settings) {
            var tool = connectable.get(type.kind());
            if (tool != null) tool.kind().requireSameDeclaration(type.kind());
        }
    }

    /**
     * A tool that this instance turns off is one of them. A stored connection can also be of a kind that is
     * not one of them. It then needs no adapter to end.
     */
    public Set<IntegrationKind> connectableKinds() {
        return connectable.keySet();
    }

    @Override
    public Map<String, Connections.Tool> tools() {
        return connectable.values().stream()
                .collect(Collectors.toUnmodifiableMap(
                        tool -> tool.kind().path(),
                        tool -> new Connections.Tool(
                                tool.turnedOn(),
                                tool.kind().family().name(),
                                tool.kind().displayName())));
    }

    List<IntegrationKind> sourceKinds() {
        return readable.stream()
                .filter(kind -> kind.family() == IntegrationFamily.SCM)
                .sorted()
                .toList();
    }

    boolean publicRepositoryProvesAccess(IntegrationKind kind) {
        var tool = connectable.get(kind);
        return tool != null && tool.publicRepositoryProvesAccess();
    }

    boolean storesDataByConnection(IntegrationKind kind) {
        var tool = connectable.get(kind);
        return tool != null && tool.storesDataByConnection();
    }

    /** Whether a workspace can have more than one connection of the tool: only where an admin can choose between them. */
    boolean severalConnections(IntegrationKind kind) {
        return connectable.containsKey(kind)
                && (kind.family() == IntegrationFamily.SCM || kind.equals(IntegrationKind.OUTLINE));
    }

    boolean turnedOn(IntegrationKind kind) {
        var tool = connectable.get(kind);
        return tool != null && tool.turnedOn();
    }

    ConnectableTool.@Nullable ScopeWordsDTO scope(IntegrationKind kind) {
        var tool = connectable.get(kind);
        return tool == null ? null : tool.scope();
    }

    /**
     * The tools whose stored settings this version can read. A connection of another tool can remain after a downgrade,
     * and one such row fails every query that loads its settings, so a query for more than one tool asks for these.
     */
    Set<IntegrationKind> readableKinds() {
        return readable;
    }
}
