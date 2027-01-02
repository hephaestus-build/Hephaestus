package de.tum.cit.aet.hephaestus.context.evidence.pin;

import java.io.Serial;
import org.springframework.dao.TransientDataAccessResourceException;

/** Retry the operation without recording a judgment about the evidence. */
final class EvidenceUnavailable extends TransientDataAccessResourceException {
    @Serial
    private static final long serialVersionUID = 1L;

    EvidenceUnavailable() {
        super("Evidence could not be checked now");
    }
}
