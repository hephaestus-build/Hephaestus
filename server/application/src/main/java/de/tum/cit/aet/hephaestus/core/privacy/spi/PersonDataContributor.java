package de.tum.cit.aet.hephaestus.core.privacy.spi;

import java.util.List;
import org.springframework.core.Ordered;
import tools.jackson.databind.JsonNode;

/**
 * Each store must implement all three operations. Selection contains stable row keys, not content.
 * Export and erasure use those keys and the original frozen scope for projection or redaction values.
 * Neither operation may resolve the subject again. A live-predicate store may additionally erase rows
 * matching the frozen scope at execution time; export always uses frozen row keys.
 * Contributors must be idempotent. Database writes and the step receipt commit together.
 *
 * <p>A step waits for a database lock within the session's {@code lock_timeout}: the erasure pass holds the
 * person-data copy fence, a lock's holder can wait for that fence, and PostgreSQL sees no cycle between them. A lock
 * timeout ends the pass without a failure, and a later pass continues from the step. This holds for the team
 * redaction lock too ({@code TeamRedactionLock}).
 */
public interface PersonDataContributor extends Ordered {
    String store();

    PersonDataSelection select(PersonScope person);

    /** Export the subject's data; affected proof about others contributes only cleanup ids and counts. */
    List<JsonNode> export(PersonDataSelection selection, PersonScope frozenScope);

    /**
     * Erase the selection and return the count for the store's receipt. After a Resume, a store whose step already ran
     * gets only the rows that the Resume added ({@link PersonDataSelection#unerased()}), and its count adds to the
     * earlier one, so it counts only what it erases for those rows. A store that defers a selected row to a later state also erases what matches
     * the frozen scope now, so a pass that runs it again after a Resume also reaches that row.
     */
    long erase(PersonDataSelection selection, PersonScope frozenScope);

    /** A volatile store erases current matches of the frozen scope and does not invalidate a preview as rows arrive. */
    default boolean selectionMustStayUnchanged() {
        return true;
    }

    /**
     * Stop admitted writers before any store is erased. Repeat calls must be safe. The frozen scope lets a store's
     * custody also cover what the frozen selection cannot name, such as rows that an interrupted attempt or an older
     * selection left out.
     */
    default void prepareErasure(PersonDataSelection selection, PersonScope frozenScope) {}

    default List<ExternalDelivery> externalDeliveries(PersonDataSelection selection) {
        return List.of();
    }

    @Override
    default int getOrder() {
        return 0;
    }

    record ExternalDelivery(long workspaceId, String locator) {}
}
