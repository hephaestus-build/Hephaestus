package de.tum.cit.aet.hephaestus.context.access.spi;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;

/** Checks active membership and binds the reader to the transaction that loads their private work. */
public interface WorkReaders {
    long require(PersonAct act, long workspaceId);
}
