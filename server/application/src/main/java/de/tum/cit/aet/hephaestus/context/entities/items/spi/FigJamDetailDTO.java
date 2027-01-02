package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

public record FigJamDetailDTO(
        @Nullable Visible submittedBy,
        @Nullable Instant submittedAt,
        @NonNull List<FigJamSectionDTO> sections) {}
