package de.tum.cit.aet.hephaestus.core.privacy.spi;

/**
 * Removes the data that a provider sync stored again for an erased identity, with the erasure's own stores (#6185).
 * Erasure recovery runs every repair before it opens access.
 */
public interface RestrictedRowRepair {
    /** Repairs each erased identity whose rows show data again; returns how many identities it repaired. */
    int repairAll();
}
