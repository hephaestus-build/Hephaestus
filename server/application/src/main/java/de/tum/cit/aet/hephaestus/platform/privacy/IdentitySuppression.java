package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import java.util.List;
import java.util.UUID;

/** The account owner keeps the restriction after the request releases its temporary hold. */
public interface IdentitySuppression {
    void suppress(
            PersonScope scope,
            UUID requestId,
            boolean externalCopiesRemoved,
            boolean externalCopiesUnconfirmed,
            List<String> copyDigests);

    void release(UUID requestId);
}
