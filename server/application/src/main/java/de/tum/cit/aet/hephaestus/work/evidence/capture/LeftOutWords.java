package de.tum.cit.aet.hephaestus.work.evidence.capture;

import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import tools.jackson.databind.JsonNode;

/**
 * What a capture stages in place of words that it leaves out because their author refuses AI processing of them. The
 * marker shows that a message exists and names nobody. The source that holds it is partial and states
 * {@link #LIMITATION}; see {@link SourceCaptureState.Available#readsAsComplete} for what that still allows.
 */
public interface LeftOutWords {
    String MARKER = "A message that Hephaestus may not read.";
    String LIMITATION = SourceCaptureState.Available.WORDS_LEFT_OUT;

    /** Whether one of these staged messages holds the marker in place of the words of its {@code field}. */
    static boolean in(JsonNode messages, String field) {
        return messages.valueStream()
                .anyMatch(message -> MARKER.equals(message.path(field).asString("")));
    }
}
