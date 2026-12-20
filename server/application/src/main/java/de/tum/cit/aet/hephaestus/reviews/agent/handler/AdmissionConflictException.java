package de.tum.cit.aet.hephaestus.reviews.agent.handler;

import java.io.Serial;
import org.springframework.modulith.NamedInterface;

/** The current attempt or feedback package no longer matches the admitted results. */
@NamedInterface(name = "admission", propagate = false)
public final class AdmissionConflictException extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;
}
