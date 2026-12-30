package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

public record OutlineDetailDTO(
        @Nullable String text,
        @Nullable Visible author,
        @Nullable Instant publishedAt,
        @Nullable String revision) {}
