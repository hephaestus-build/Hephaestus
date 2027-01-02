package de.tum.cit.aet.hephaestus.reviews.runs;

import org.springframework.modulith.NamedInterface;

/** Request cleanup before the source of the cases goes away. */
@NamedInterface(name = "review", propagate = false)
public interface CalibrationPurge {
    void workspace(long workspace, boolean includeUnbound);
}
