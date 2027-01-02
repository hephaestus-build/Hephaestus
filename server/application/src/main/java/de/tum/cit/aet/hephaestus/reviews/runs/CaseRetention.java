package de.tum.cit.aet.hephaestus.reviews.runs;

import org.springframework.modulith.NamedInterface;

/** The batch driver starts one pass even when no batch is due. */
@NamedInterface(name = "review", propagate = false)
public interface CaseRetention {
    void purge();
}
