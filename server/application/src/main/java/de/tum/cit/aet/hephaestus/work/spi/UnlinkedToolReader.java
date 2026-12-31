package de.tum.cit.aet.hephaestus.work.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import java.util.List;

/**
 * Says who may read a tool that is no identity provider, so that nobody can link an account of it. For every other tool
 * the core checks the linked account itself and asks nobody.
 */
public interface UnlinkedToolReader {
    IntegrationKind kind();

    /** The connections through which the account may read work. Read local data only: the core asks in its transaction. */
    List<ProviderReference.Origin> connections(long workspaceId, long accountId);
}
