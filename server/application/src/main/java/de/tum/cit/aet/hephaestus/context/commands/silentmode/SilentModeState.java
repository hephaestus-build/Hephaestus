package de.tum.cit.aet.hephaestus.context.commands.silentmode;

import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Silent mode as stored.
 *
 * @param revision the value that a request to turn silent mode off names; null while no row exists
 */
public record SilentModeState(
        boolean engaged,
        @Nullable String reason,
        @Nullable Instant changedAt,
        @Nullable Long changedByAccountId,
        @Nullable UUID revision) {

    /** The tag while no row exists. No revision has this form. */
    private static final String NO_ROW = "none";

    static final SilentModeState WITHOUT_ROW = new SilentModeState(true, null, null, null, null);

    String tag() {
        return revision == null ? NO_ROW : revision.toString();
    }
}
