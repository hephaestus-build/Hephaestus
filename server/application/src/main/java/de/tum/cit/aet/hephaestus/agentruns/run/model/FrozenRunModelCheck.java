package de.tum.cit.aet.hephaestus.agentruns.run.model;

import tools.jackson.databind.JsonNode;

/** Asks about a model that a run froze earlier, without an admission: it locks and prices nothing. */
@FunctionalInterface
public interface FrozenRunModelCheck {
    /**
     * Whether the route's tier slot and its available model are still the ones of {@code frozen}, by the comparison of
     * {@link RunModelAdmission#readmit}. A frozen model that cannot be read answers no.
     */
    boolean stillResolvesTo(ModelRoute route, JsonNode frozen);
}
