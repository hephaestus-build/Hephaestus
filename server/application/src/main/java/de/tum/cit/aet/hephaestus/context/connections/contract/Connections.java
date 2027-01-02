package de.tum.cit.aet.hephaestus.context.connections.contract;

import java.util.Map;

public interface Connections {
    /** Connection adapters by their lower-case tool path. */
    Map<String, Tool> tools();

    record Tool(boolean turnedOn, String family, String displayName) {}
}
