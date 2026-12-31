package de.tum.cit.aet.hephaestus.agentruns.run;

import java.io.Serial;
import org.springframework.modulith.NamedInterface;

/** A write named a claim that no longer holds its run: another claim, a cancel or an end took it. */
@NamedInterface(name = "runs", propagate = false)
public class StaleRunException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;

    public StaleRunException() {
        super("The run is no longer held under this claim");
    }
}
