package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryKey;
import java.util.Optional;
import java.util.function.Consumer;

/** The repository and range of a review, after the workspace grant was checked. */
public interface ReviewRepositoryPreparer {
    /** The reviewed repository of pinned work, authorized for the workspace: what {@link #fetch} syncs. */
    record Remote(RepositoryKey key, String cloneUrl, IntegrationKind kind, ScmCapturedWork work, long connectionId) {}

    record PreparedReview(RepositoryKey key, String head, String base) {}

    boolean isEnabled();

    Remote remote(ItemSnapshot pinned, ScmCapturedWork work);

    void fetch(Remote remote);

    PreparedReview prepareNow(Remote remote);

    Optional<PreparedReview> inMirror(Remote remote);

    void forEachMessage(PreparedReview range, Consumer<String> message);
}
