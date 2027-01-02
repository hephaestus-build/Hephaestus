package de.tum.cit.aet.hephaestus.context.connections.connection;

import com.fasterxml.jackson.annotation.JsonTypeInfo;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * What a workspace admin sends to connect an integration: one body for each kind. Each provider owns its fields and
 * registers its body as a {@link ConnectionRequestType}. A new source names the account and optional projects.
 * A token reconnect names the connection that must already belong to this workspace.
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

    default @Nullable Long connectionId() {
        return null;
    }

    default @Nullable Source source() {
        return null;
    }

    record Source(
            String path, @Nullable Long accountId, @Nullable Set<Long> projects) {}

    default @Nullable String serverUrl() {
        return null;
    }

    default @Nullable String token() {
        return null;
    }
}
