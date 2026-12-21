package de.tum.cit.aet.hephaestus.mentor.runtime;

import java.io.Serial;

/**
 * An attempt's failure with its class and stack only. The attempt sends the model call and parses its reply, so the
 * message or a cause can quote model, provider or Slack text, which no log may carry.
 */
final class TextlessFailure extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    TextlessFailure(Throwable failed) {
        super(failed.getClass().getName(), null, false, true);
        setStackTrace(failed.getStackTrace());
    }
}
