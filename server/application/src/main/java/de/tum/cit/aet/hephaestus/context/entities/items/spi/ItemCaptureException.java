package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.io.Serial;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import org.jspecify.annotations.Nullable;

public class ItemCaptureException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    private final ItemCaptureCode code;

    public ItemCaptureException(ItemCaptureCode code, String message) {
        super(message);
        this.code = code;
    }

    public ItemCaptureException(ItemCaptureCode code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public ItemCaptureCode code() {
        return code;
    }

    /** The first consent refusal in the failure's cause chain, or null when no cause is one. */
    public static @Nullable ItemCaptureException consentRefusalIn(Throwable failure) {
        Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        for (@Nullable Throwable current = failure;
                current != null && visited.add(current);
                current = current.getCause()) {
            if (current instanceof ItemCaptureException capture && capture.code() == ItemCaptureCode.CONSENT_WITHHELD) {
                return capture;
            }
        }
        return null;
    }
}
