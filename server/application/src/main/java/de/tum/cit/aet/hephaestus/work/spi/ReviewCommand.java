package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import java.util.Locale;
import org.jspecify.annotations.Nullable;

/**
 * The grammar of the one comment command, {@code /hephaestus review}, on every provider. A comment counts only when it
 * holds the command and nothing else, in any letter case and with surrounding white space, as the user guide says. It
 * takes no argument.
 */
@SourceControlContract
public interface ReviewCommand {
    static boolean matches(@Nullable String comment) {
        return comment != null && comment.strip().toLowerCase(Locale.ROOT).equals("/hephaestus review");
    }
}
