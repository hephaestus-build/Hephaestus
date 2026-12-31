package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.List;

/**
 * Selection and erasure use stable row keys. An erasure uses the original frozen scope for redaction.
 * A live store may additionally erase rows matching the frozen scope at execution time.
 * Contributors must be idempotent. Database writes and the step receipt commit together.
 *
 * <p>A step waits for a database lock within the session's {@code lock_timeout}: the erasure pass holds the
 * person-data copy fence, a lock's holder can wait for that fence, and PostgreSQL sees no cycle between them. A lock
 * timeout ends the pass without a failure, and a later pass continues from the step.
 */
public interface PersonDataContributor {
    String store();

    PersonDataSelection select(PersonScope person);

    /**
     * The rows that still hold something of the person after the step. An erasure asks at its end, erases these rows
     * too, and stops for an administrator if it keeps finding some. A store whose step keeps rows that {@link #select}
     * finds overrides this and says why such a row holds nothing more to erase.
     */
    default PersonDataSelection left(PersonScope person) {
        return select(person);
    }

    /**
     * Erase the selection and return the count for the store's receipt. A stable step that repeats its redaction
     * gets the whole selection. When it grew, count only the rows that {@link PersonDataSelection#unerased()} names:
     * their count adds to the earlier one. Other stable steps get only those rows when the selection grows.
     */
    long erase(PersonDataSelection selection, PersonScope frozenScope);

    /** Repeat an idempotent step over its frozen scope even when it has a receipt. */
    default boolean reapplyOnRetry() {
        return false;
    }

    /** A volatile store erases current matches of the frozen scope and does not invalidate a preview as rows arrive. */
    default boolean selectionMustStayUnchanged() {
        return true;
    }

    /**
     * Tell the readers that keep words of these rows outside the database. The admission calls it in its transaction,
     * also when the erasure then waits or stops, and each resume calls it again.
     */
    default void admitErasure(PersonDataSelection selection, PersonScope frozenScope) {}

    /**
     * Stop admitted writers before any store is erased. Repeat calls must be safe. The frozen scope lets a store's
     * custody also cover what the frozen selection cannot name, such as rows that an interrupted attempt or an older
     * selection left out.
     */
    default void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {}

    default List<ExternalDelivery> externalDeliveries(PersonDataSelection selection) {
        return List.of();
    }
}
