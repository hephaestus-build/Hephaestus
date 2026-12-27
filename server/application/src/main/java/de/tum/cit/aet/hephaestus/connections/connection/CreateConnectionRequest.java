package de.tum.cit.aet.hephaestus.connections.connection;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import de.tum.cit.aet.hephaestus.accounts.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.jspecify.annotations.Nullable;

/**
 * What a workspace admin sends to connect an integration: one body for each kind. Each provider owns its fields and
 * registers its body as a {@link ConnectionRequestType}. Every body reaches a strategy as a server address and a
 * token, so the strategies see no wire type.
 */
@JsonTypeInfo(
        use = JsonTypeInfo.Id.NAME,
        include = JsonTypeInfo.As.EXISTING_PROPERTY,
        property = "kind",
        visible = true)
public interface CreateConnectionRequest extends RequiresRecentSignIn.OptionalCredential {
    @Override
    default boolean suppliesCredential() {
        return token() != null;
    }

    /** The {@code kind} as the caller wrote it. {@link #integration()} decides. */
    String kind();

    /** The kind that this body connects. The type gives it, so no second {@code kind} in the JSON can change it. */
    IntegrationKind integration();

    default @Nullable String serverUrl() {
        return null;
    }

    default @Nullable String token() {
        return null;
    }
}
