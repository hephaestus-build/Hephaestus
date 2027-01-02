package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectInitiation;
import io.swagger.v3.oas.annotations.media.Schema;
import java.net.URI;
import java.time.Instant;
import org.jspecify.annotations.NonNull;

@Schema(description = "What an admin must do before the integration is connected")
public record ConnectionNextActionDTO(
        @NonNull Type type,

        @Schema(description = "The provider's page. Open it in the browser that sent this request.") @NonNull
        URI url,

        @Schema(description = "When this request to connect ends. Send it again for a new page.") @NonNull
        Instant expiresAt) {
    public enum Type {
        REDIRECT,
    }

    public static ConnectionNextActionDTO redirect(ConnectInitiation.RedirectToVendor redirect) {
        return new ConnectionNextActionDTO(
                Type.REDIRECT, redirect.vendorUrl(), redirect.state().expiresAt());
    }
}
