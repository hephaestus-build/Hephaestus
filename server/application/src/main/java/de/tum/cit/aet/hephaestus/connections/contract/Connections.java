package de.tum.cit.aet.hephaestus.connections.contract;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Map;

public interface Connections {
    /** Each connection adapter and whether this instance turns it on. */
    Map<IntegrationKind, Boolean> tools();
}
