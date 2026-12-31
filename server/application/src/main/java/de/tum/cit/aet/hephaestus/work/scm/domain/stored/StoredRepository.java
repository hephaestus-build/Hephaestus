package de.tum.cit.aet.hephaestus.work.scm.domain.stored;

import org.jspecify.annotations.Nullable;

public record StoredRepository(
        long id,
        long providerId,
        long nativeId,
        String path,
        @Nullable String url) {}
