package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectableTool;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** The tools that a workspace can connect in this version, from what each tool's folder registers. */
@Component
public class IntegrationCatalog {
    private final Set<IntegrationKind> connectable;

    public IntegrationCatalog(List<ConnectableTool> tools) {
        connectable = tools.stream().map(ConnectableTool::kind).collect(Collectors.toUnmodifiableSet());
        if (connectable.size() != tools.size()) {
            throw new IllegalStateException("Two connectable tools of one kind: " + tools);
        }
    }

    /**
     * A tool that this instance turns off is one of them. A stored connection can also be of a kind that is
     * not one of them. It then needs no adapter to end.
     */
    public Set<IntegrationKind> connectableKinds() {
        return connectable;
    }
}
