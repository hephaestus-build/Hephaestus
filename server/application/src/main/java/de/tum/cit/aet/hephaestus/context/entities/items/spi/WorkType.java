package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * One type of work as one tool has it.
 *
 * @param code the tool's own name for it, for example {@code merge_request}; clients put it in addresses and filters
 * @param kind the stored kind behind it, which tools can share
 * @param statuses in the tool's order; an item is in the first one that applies, or in none. Empty if the tool or
 *     Hephaestus keeps no fact that says who has the next step
 */
public record WorkType(String code, ItemKind kind, List<Status> statuses) {
    public WorkType {
        statuses = List.copyOf(statuses);
        if (!code.matches("[a-z][a-z_]*")) throw new IllegalArgumentException("Invalid type of work");
        if (statuses.stream().map(Status::code).distinct().count() != statuses.size())
            throw new IllegalArgumentException("One type names a status twice");
    }

    /** The key of this type: the tool and its own name of the kind. It stands in addresses and never changes. */
    public String key(IntegrationKind tool) {
        return tool.path() + "." + code;
    }

    /** A type with activity only. */
    public WorkType(String code, ItemKind kind) {
        this(code, kind, List.of());
    }

    /**
     * @param open whether work in this status is not finished
     * @param waitsFor which people of the item have the next step; null if it waits for nobody
     */
    public record Status(
            String code,
            String label,
            boolean open,
            @Nullable WaitsFor waitsFor) {
        public Status {
            if (!code.matches("[a-z][a-z_]*") || label.isBlank() || (!open && waitsFor != null))
                throw new IllegalArgumentException("Invalid status");
        }

        public static Status open(String code, String label, @Nullable WaitsFor waitsFor) {
            return new Status(code, label, true, waitsFor);
        }

        public static Status finished(String code, String label) {
            return new Status(code, label, false, null);
        }
    }

    public enum WaitsFor {
        AUTHOR,
        REVIEWER,
        ASSIGNEE,
    }
}
