package de.tum.cit.aet.hephaestus.work.scm.domain.stored;

import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** @param changedAt when the tool last changed the repository; null when its rows do not say it */
public record StoredRepository(
        long id,
        long providerId,
        long nativeId,
        String path,
        @Nullable String url,
        @Nullable Instant changedAt) {}
