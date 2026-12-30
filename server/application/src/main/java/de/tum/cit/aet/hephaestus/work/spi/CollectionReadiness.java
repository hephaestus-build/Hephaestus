package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.List;
import java.util.function.Predicate;

public interface CollectionReadiness {
    List<State> active(long workspaceId, Predicate<IntegrationKind> readable);

    record State(IntegrationKind kind, boolean usable, boolean selected, boolean firstRead, boolean failed) {}
}
