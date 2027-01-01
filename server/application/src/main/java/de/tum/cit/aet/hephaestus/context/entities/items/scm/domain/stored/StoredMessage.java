package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** A comment on the issue or the change itself, on no line. */
public record StoredMessage(
        long nativeId,
        @Nullable ProviderUser author,
        @Nullable String body,
        boolean authoredTextErased,
        @Nullable Instant createdAt,
        @Nullable Instant updatedAt) {}
