package de.tum.cit.aet.hephaestus.connections.contract;

import java.util.Set;

public interface Connections {
    /** The names of the tools this instance turns on, as they appear in webhook paths. */
    Set<String> enabledTools();
}
