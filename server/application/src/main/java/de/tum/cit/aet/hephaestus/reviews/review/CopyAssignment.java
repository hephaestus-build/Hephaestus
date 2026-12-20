package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

/** A result can outlive the job whose receipt names the people it copied. */
@NamedInterface(name = "review", propagate = false)
@RawObservationAccess
public record CopyAssignment(@Nullable UUID jobId, @Nullable UUID resultId) {}
