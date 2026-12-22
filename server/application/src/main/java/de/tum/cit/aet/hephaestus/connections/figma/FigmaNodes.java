package de.tum.cit.aet.hephaestus.connections.figma;

import java.util.Map;
import java.util.Set;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.JsonNode;

/** Raw dependencies can include other teams' work. Filter before storage, logging or use as evidence. */
@NamedInterface(name = "api", propagate = false)
public record FigmaNodes(Map<String, FigmaNodes.Node> nodes) {
    @NamedInterface(name = "api", propagate = false)
    public record Node(JsonNode document, JsonNode components, JsonNode styles, Set<String> componentSetIds) {
        @Override
        public String toString() {
            return "Node[redacted]";
        }
    }
}
