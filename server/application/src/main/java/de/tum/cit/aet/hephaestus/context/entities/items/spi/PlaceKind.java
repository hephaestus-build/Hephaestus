package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Words;
import java.util.List;
import java.util.Set;

/**
 * One level of a tool's own structure, for example an organization or a channel.
 *
 * @param within the kinds that can directly contain this one; empty for a place that can only stand at the top
 * @param roles what the tool calls a person's role in such a place, highest first; empty if Hephaestus knows no role there
 */
public record PlaceKind(String code, Words name, Set<String> within, List<Role> roles) {
    public record Role(String code, String name) {}

    public PlaceKind {
        within = Set.copyOf(within);
        roles = List.copyOf(roles);
    }

    public PlaceKind(String code, Words name, Set<String> within) {
        this(code, name, within, List.of());
    }
}
