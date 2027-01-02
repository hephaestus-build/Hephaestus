package de.tum.cit.aet.hephaestus.platform.privacy.spi;

/** A {@link PersonDataContributor} whose rows have readers that keep words of them outside the database. */
public interface TellsReaders {
    /**
     * Tells the readers. The admission calls it in its transaction, also when the erasure then waits or stops, and each
     * resume calls it again.
     */
    void admitErasure(PersonDataSelection selection, PersonScope frozenScope);
}
