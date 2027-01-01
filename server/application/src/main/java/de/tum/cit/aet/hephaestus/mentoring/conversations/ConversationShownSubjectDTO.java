package de.tum.cit.aet.hephaestus.mentoring.conversations;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

@Schema(description = "What a question was about, as the reader may open it now")
public record ConversationShownSubjectDTO(
        @NonNull String itemId,

        @Schema(
                description =
                        "The part of the item. Absent for the whole item and for work that the reader cannot open")
        @Nullable
        String part,

        @Schema(description = "The revision that the page showed. Absent where the part would be hidden") @Nullable
        String revision,

        @Schema(description = "The item now. Work that the reader cannot open is unavailable, whatever the reason")
        @NonNull
        ProviderReference reference) {}
