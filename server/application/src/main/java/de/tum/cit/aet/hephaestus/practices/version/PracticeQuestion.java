package de.tum.cit.aet.hephaestus.practices.version;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.Objects;
import java.util.regex.Pattern;
import org.springframework.modulith.NamedInterface;

/**
 * One question of a practice that Hephaestus asks on its own, in the order of the definition. A Not met names the
 * first question that the work does not answer yes, by its key, and quotes its text as the criterion.
 *
 * @param key stable within the practice; a problem of a Not met carries it
 * @param text one question, which a reviewer can answer yes, no or open from the captured work, without space around it
 */
@NamedInterface(name = "version", propagate = false)
@Schema(additionalProperties = Schema.AdditionalPropertiesValue.FALSE)
public record PracticeQuestion(
        @JsonProperty(required = true) String key,
        @JsonProperty(required = true) String text) implements ClosedPracticeInput {
    /** The shape of a problem key, so the key of a question is the key of its problem. */
    public static final String KEY_PATTERN = "[a-z0-9][a-z0-9-]{0,63}";

    /** The questions of one practice. Each question costs a model call, and the call budget fits them. */
    public static final int MAX_COUNT = 3;

    public static final int TEXT_MAX_LENGTH = 500;

    /** Every space that the runtime's {@code trim} removes. Java's {@code strip} keeps some, as a no-break space. */
    private static final Pattern EDGE_SPACE =
            Pattern.compile("\\A[\\p{IsWhite_Space}\\x{FEFF}]+|[\\p{IsWhite_Space}\\x{FEFF}]+\\z");

    /**
     * The runtime trims the quote of a Not met, and admission compares that quote with the question. Both a saved and a
     * stored question pass here, so a question that was stored with space around it compares too.
     */
    public PracticeQuestion {
        Objects.requireNonNull(key);
        text = EDGE_SPACE.matcher(Objects.requireNonNull(text)).replaceAll("");
    }
}
