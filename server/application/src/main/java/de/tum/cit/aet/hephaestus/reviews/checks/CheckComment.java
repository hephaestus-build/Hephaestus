package de.tum.cit.aet.hephaestus.reviews.checks;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "check", propagate = false)
public interface CheckComment {
    @NamedInterface(name = "check", propagate = false)
    record Summary(String text, Instant createdAt, @Nullable Instant sentAt) {}

    Optional<Summary> summary(long workspaceId, long developerId, UUID reviewId, long itemId, UUID checkId);
}
