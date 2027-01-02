package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackReplyDeletion;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** The frozen rows of the {@link SlackReplyDeletion#STORE} store: a message each, or a DM's unconfirmed answers. */
final class SlackReplyRows {
    private SlackReplyRows() {}

    static String locator(PersonDataSelection.RowKey row) {
        return Objects.requireNonNull(row.columns().get("locator"));
    }

    static ExternalDelivery delivery(PersonDataSelection.RowKey row) {
        return new ExternalDelivery(
                Long.parseLong(Objects.requireNonNull(row.columns().get("workspace_id"))), locator(row));
    }

    /** The frozen replies that a delete can reach. */
    static List<ExternalDelivery> messages(@Nullable PersonDataSelection frozen) {
        return frozen == null
                ? List.of()
                : frozen.rows().stream()
                        .map(SlackReplyRows::delivery)
                        .filter(reply -> SlackReplyDeletion.namesMessage(reply.locator()))
                        .toList();
    }

    /** The message that a row names in its workspace, without the DM. */
    static String message(PersonDataSelection.RowKey row) {
        return row.columns().get("workspace_id") + " " + SlackReplyDeletion.messageOf(locator(row));
    }

    /** The DM in its workspace whose unconfirmed answers the row stands for, or null for a row that names a message. */
    static @Nullable String unconfirmedDm(PersonDataSelection.RowKey row) {
        String dm = SlackReplyDeletion.unconfirmedDm(locator(row));
        return dm == null ? null : row.columns().get("workspace_id") + " " + dm;
    }

    /**
     * The frozen rows without each unconfirmed line whose DM has a line in {@code current}. The line counts every such
     * answer of its DM, so a second one would count the same answers again.
     */
    static List<PersonDataSelection.RowKey> withoutReplaced(
            List<PersonDataSelection.RowKey> frozen, Collection<PersonDataSelection.RowKey> current) {
        var replaced = current.stream()
                .map(SlackReplyRows::unconfirmedDm)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        return frozen.stream()
                .filter(row -> {
                    String dm = unconfirmedDm(row);
                    return dm == null || !replaced.contains(dm);
                })
                .toList();
    }
}
