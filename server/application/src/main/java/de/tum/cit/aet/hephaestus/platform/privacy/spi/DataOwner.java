package de.tum.cit.aet.hephaestus.platform.privacy.spi;

import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.EnumNamingStrategies;
import tools.jackson.databind.JsonNode;

/**
 * One module's part of a person's request: where it finds the person, the file that it discloses, and what it erases.
 * Platform assembles the file, orders the steps and commits each step with its receipt.
 */
public interface DataOwner {
    enum Owner {
        MENTORING,
        PLANS,
        REVIEWS,
        LEARNING,
        WORK,
        DELIVERY,
        NOTIFICATIONS,
        AI,
        CONNECTIONS,
        WORKSPACES,
        EVALUATION,
        ACCOUNTS
    }

    Owner owner();

    /** The module's stores by name. The erasure keeps a receipt for each one. */
    Map<String, Step> stores();

    List<Section> export(ExportRequest request);

    /** Work finds the sources that name the person. Reviews adds the jobs and results that cite them. */
    default PersonScope withSources(PersonScope person) {
        throw new IllegalStateException("This module knows nothing more about a person");
    }

    /** The purge takes the account's actions and notices before any other reference. */
    default void eraseActions(long accountId) {
        throw new IllegalStateException("This module keeps no actions for an account");
    }

    /** Join the transaction that ends the account. Its tombstone prevents cascading removal. */
    default void eraseReferences(long accountId) {
        throw new IllegalStateException("This module keeps nothing else for an account");
    }

    /**
     * What the runner must know of a store.
     *
     * @param stable whether a preview is refused when the store selects other rows since. A live store erases the
     *     current matches on every pass
     * @param reapplies whether the step runs again after its receipt, over the rows that still name the person
     * @param locksWorkspaces whether the step locks workspace rows, which come before the account rows
     * @param latePlaces whether the erasure goes on when the store finds a new place after the confirmation, and asks
     *     about it at its end ({@link PersonDataContributor#latePlaces()})
     */
    record Policy(boolean stable, boolean reapplies, boolean locksWorkspaces, boolean latePlaces) {
        /**
         * What the store's step still erases, or null when it is done. A live step and a step that repeats its
         * redaction use the whole selection, even with a receipt (#6208). For other steps a receipt covers the whole
         * selection. Without one, the step erases the rows marked as unerased, or the whole selection if none are
         * marked. The export reads what a step will redact by the same rule (#5668).
         */
        public @Nullable PersonDataSelection stillErases(PersonDataSelection selection, boolean receipt) {
            if (!stable || reapplies) return selection;
            if (receipt) return null;
            return selection.unerased().isEmpty() ? selection : new PersonDataSelection(selection.unerased());
        }
    }

    /** One registered erasure step. Only the owner can export its records. */
    final class Step {
        private final PersonDataRows operations;
        private final PersonDataCatalog.Store store;
        private final Policy policy;

        Step(PersonDataRows operations, PersonDataCatalog.Store store) {
            this.operations = operations;
            this.store = store;
            this.policy = new Policy(
                    store.selectionMustStayUnchanged(),
                    store.reapplyOnRetry(),
                    store instanceof HoldsWorkspaceRows,
                    store.latePlaces());
        }

        public Policy policy() {
            return policy;
        }

        public PersonDataSelection select(PersonScope scope) {
            return operations.select(store, scope);
        }

        public PersonDataSelection left(PersonScope scope) {
            return operations.left(store, scope);
        }

        public List<ExternalDelivery> externalDeliveries(PersonDataSelection selection) {
            return store.externalDeliveries(selection);
        }

        public void admit(PersonDataSelection selection, PersonScope scope) {
            if (store instanceof TellsReaders readers) readers.admitErasure(selection, scope);
        }

        /** Stop the admitted writers before any step runs, outside the receipt transaction. */
        public void prepare(PersonDataSelection selection, PersonScope scope) {
            operations.prepare(store, selection, scope);
        }

        public void lockWorkspaces(PersonDataSelection selection, PersonScope scope) {
            ((HoldsWorkspaceRows) store).holdWorkspaceRows(selection, scope);
        }

        /** Join the transaction that commits the receipt and return its row count. */
        public long erase(PersonDataSelection selection, PersonScope scope) {
            return operations.erase(store, selection, scope);
        }
    }

    sealed interface ExportRequest permits Current, Selected {}

    record Current(long accountId) implements ExportRequest {}

    /** The person, and the rows of this module alone that the file discloses. */
    record Selected(PersonScope scope, Map<String, PersonDataSelection> selections) implements ExportRequest {
        public Selected {
            selections = Map.copyOf(selections);
        }
    }

    /** The named fields of the file in wire order. The records beside them use the stable store names. */
    enum PortableField {
        ACCOUNT,
        IDENTITIES,
        WORKSPACE_MEMBERSHIPS,
        FEATURE_FLAGS,
        PREFERENCES,
        AUTH_EVENTS,
        AI_CHOICE,
        NOTIFICATION_PREFERENCES,
        PASSKEYS,
        FEEDBACK_RECEIVED,
        FEEDBACK_RESPONSES,
        RECURRING_FEEDBACK,
        PROFILE,
        CONVERSATION_HISTORY,
        SLACK_DIRECT_MESSAGES,
        PERSONAL_MESSAGES,
        CAPTURED_WORK,
        BOARD_REVIEW_CHECKS,
        GOALS,
        PLAN_STEPS;

        public String key() {
            return EnumNamingStrategies.LOWER_CAMEL_CASE.convertEnumToExternalName(null, null, name());
        }
    }

    /** The name is the existing file key. The value holds only the fields that the owner chose to disclose. */
    record Section(String name, JsonNode value) {
        public Section(PortableField field, JsonNode value) {
            this(field.key(), value);
        }
    }
}
