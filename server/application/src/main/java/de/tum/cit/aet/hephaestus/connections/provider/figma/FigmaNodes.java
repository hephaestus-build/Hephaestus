package de.tum.cit.aet.hephaestus.connections.provider.figma;

import java.util.Map;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/** Raw dependencies can include other teams' work. Filter before storage, logging or use as evidence. */
public record FigmaNodes(Map<String, FigmaNodes.Node> nodes) {
    public record Node(JsonNode document, JsonNode components, JsonNode styles, Set<String> componentSetIds) {
        @Override
        public String toString() {
            return "Node[redacted]";
        }
    }
}
