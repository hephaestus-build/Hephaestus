package de.tum.cit.aet.hephaestus.connections.contract;

import java.util.List;
import org.jspecify.annotations.Nullable;

/** Stored source identities for stopped conversion, including disconnected sources. */
public interface HistoricalConnections {
    List<Source> sources(long workspace);

    record Source(long id, String tool, @Nullable String origin) {}
}
