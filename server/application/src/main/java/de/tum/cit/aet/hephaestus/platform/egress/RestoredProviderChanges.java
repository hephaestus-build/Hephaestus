package de.tum.cit.aet.hephaestus.platform.egress;

/** Recovery must hold provider changes in its transaction if the backup stores no public address. */
public interface RestoredProviderChanges {
    void holdIfAddressMissing();
}
