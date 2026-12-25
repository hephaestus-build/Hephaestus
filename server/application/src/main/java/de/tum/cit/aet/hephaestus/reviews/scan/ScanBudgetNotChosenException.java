package de.tum.cit.aet.hephaestus.reviews.scan;

import java.io.Serial;

/** Nobody has chosen the monthly budget that pays for the scan's next file. The scan stays open until someone does. */
public class ScanBudgetNotChosenException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    public ScanBudgetNotChosenException(String message) {
        super(message);
    }
}
