package de.tum.cit.aet.hephaestus.delivery.action;

import java.util.Collection;
import java.util.LinkedHashSet;

/** The action kinds that this server has no adapter or runtime for. */
record ActionAdmission(String disabled) {

    static ActionAdmission of(Collection<? extends ActionAdapter> adapters) {
        var disabled = new LinkedHashSet<>(ActionKind.names());
        for (ActionAdapter adapter : adapters) {
            if (!adapter.disabled()) disabled.remove(adapter.kind().name());
        }
        return new ActionAdmission(String.join(",", disabled));
    }
}
