package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import org.jspecify.annotations.Nullable;

/** The address of a comment that Hephaestus posted, on the page of its work. */
public interface CommentLinks {
    /** No address if the reader cannot open the work, or if the tool has none for a single comment. */
    @Nullable
    String link(ProviderReference item, String receipt);

    /** The same for the page of a work whose reader the caller checked. */
    @Nullable
    String link(IntegrationKind tool, String page, String receipt);
}
