package de.tum.cit.aet.hephaestus.context.sync.inbox;

import java.io.Serial;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "inbox", propagate = false)
public class PayloadParsingException extends RuntimeException {

    private static final Pattern CLASS_NAME =
            Pattern.compile("[A-Za-z_$][A-Za-z0-9_$]*(?:\\.[A-Za-z_$][A-Za-z0-9_$]*)+");

    private @Nullable String reportedClass;

    @Serial
    private static final long serialVersionUID = 1L;

    public PayloadParsingException(String message, Throwable cause) {
        super(message, cause);
    }

    public PayloadParsingException(String message) {
        super(message);
    }

    static PayloadParsingException reported(String failure) {
        var exception = new PayloadParsingException("The payload of the event cannot be read");
        if (failure.length() <= 255 && CLASS_NAME.matcher(failure).matches()) {
            exception.reportedClass = failure;
        }
        return exception;
    }

    @Nullable
    String reportedClass() {
        return reportedClass;
    }
}
