package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.ProviderStep;
import io.swagger.v3.oas.annotations.media.Schema;
import java.util.List;
import org.jspecify.annotations.NonNull;

@Schema(
        description =
                "What a disconnect of this connection does to its data. A client that meets a category that it does not know must say that the list is not complete")
public record DisconnectEffectsDTO(
        @NonNull @Schema(description = "What Hephaestus erases at once and cannot restore")
        List<Erased> erased,

        @NonNull @Schema(description = "What stays after the disconnect")
        List<Kept> kept,

        @NonNull
        @Schema(description = "What the admin must still do at the provider. Empty when nothing is left to do there")
        List<ProviderStep> atProvider) {

    static DisconnectEffectsDTO from(DisconnectEffects effects) {
        return new DisconnectEffectsDTO(effects.erased(), effects.kept(), effects.atProvider());
    }
}
