package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.io.Serial;

/**
 * A store's frozen selection lacks data that the store needs, such as a source that matched the person after the
 * admission, or the store was registered after the admission. The erasure stops with {@link #FAILURE_CODE}, and Resume
 * rebuilds the scope and the selection.
 */
public final class PersonDataSelectionIncomplete extends IllegalStateException {
    public static final String FAILURE_CODE = "SELECTION_INCOMPLETE";

    @Serial
    private static final long serialVersionUID = 1L;

    public PersonDataSelectionIncomplete(String message) {
        super(message);
    }
}
