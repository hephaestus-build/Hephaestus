package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import java.time.Instant;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * The grammar of the one comment command, {@code /hephaestus review}, on every provider. A comment counts only when it
 * holds the command and nothing else, in any letter case and with surrounding white space, as the user guide says. It
 * takes no argument.
 */
@SourceControlContract
public interface ReviewCommand {
    static @Nullable Long namedHuman(@Nullable Long id, @Nullable String login, boolean bot) {
        return id != null && login != null && !bot ? id : null;
    }

    static boolean matchesNewlySynced(
            @Nullable String comment, @Nullable Instant createdAt, @Nullable Instant updatedAt) {
        return matches(comment) && (updatedAt == null || updatedAt.equals(createdAt));
    }

    static boolean matches(@Nullable String comment) {
        return comment != null && comment.strip().toLowerCase(Locale.ROOT).equals("/hephaestus review");
    }
}
