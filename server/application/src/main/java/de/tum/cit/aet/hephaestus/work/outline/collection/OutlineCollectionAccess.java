package de.tum.cit.aet.hephaestus.work.outline.collection;

import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlineCollectionModel;
import de.tum.cit.aet.hephaestus.connections.provider.outline.client.model.OutlinePermission;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineCollection;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/** A collection visible to the token can still be private to a few people in Outline. */
public final class OutlineCollectionAccess {
    private OutlineCollectionAccess() {}

    /** Apply to a new registration or under the registration lock after checking the connection. */
    public static void apply(
            OutlineCollection target, long generation, Instant requestedAt, @Nullable OutlineCollectionModel answer) {
        if (answer == null
                || !target.getCollectionId().equals(answer.getId())
                || answer.getArchivedAt() != null
                || answer.getDeletedAt() != null) {
            // A capped listing can omit a collection. Withdraw proof without deleting any documents.
            target.getReaders().confirmedNotPublic();
            return;
        }
        var permission = answer.getPermission();
        if (!target.isEnabled()
                || (permission != OutlinePermission.READ && permission != OutlinePermission.READ_WRITE)) {
            target.getReaders().confirmedNotPublic();
            return;
        }
        target.getReaders().confirmedPublic(generation, requestedAt);
    }
}
