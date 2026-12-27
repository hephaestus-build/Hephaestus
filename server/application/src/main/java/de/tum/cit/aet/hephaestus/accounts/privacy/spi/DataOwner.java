package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.EnumNamingStrategies;
import tools.jackson.databind.JsonNode;

/**
 * One module's part of a person's request: where it finds the person, the file that it discloses, and what it erases.
 * Accounts runs the request. It assembles the file, decides the order of the steps, and commits each step with its
 * receipt.
 */
public interface DataOwner {
    enum Owner {
        MENTOR,
        REVIEWS,
        PRACTICES,
        WORK,
        DELIVERY,
        AI,
        CONNECTIONS,
        WORKSPACES,
        INSTANCE,
        ACCOUNTS
    }

    Owner owner();

    /** The module's stores by name. The erasure keeps a receipt for each one. */
    Map<String, Policy> stores();

    Found find(Search search);

    List<Section> export(ExportRequest request);

    /**
     * Joins the caller's transaction, which also commits the receipt. {@link Prepare} is the exception: it runs before
     * the steps, outside a transaction.
     */
    Result erase(Removal removal);

    /**
     * What the runner must know of a store.
     *
     * @param stable whether a preview is refused when the store selects other rows since. A live store erases the
     *     current matches on every pass
     * @param reapplies whether the step runs again after its receipt, over the rows that still name the person
     * @param locksWorkspaces whether the step locks workspace rows, which come before the account rows
     * @param removesOutside whether the step first removes copies outside Hephaestus, and can wait for them
     */
    record Policy(boolean stable, boolean reapplies, boolean locksWorkspaces, boolean removesOutside) {
        /**
         * What the store's step still erases, or null when it is done. A live store erases its whole selection on every
         * pass. A receipt covers every row of the selection: also unerased rows, when a server of the previous release
         * ran the step over the whole selection. Without a receipt, a step erases its unerased rows if a Resume left
         * some, and otherwise its whole selection. A step that re-applies its redaction runs over its whole selection
         * again, also with a receipt, and redacts the rows that still name the person (#6208). The export reads what a
         * step will redact by the same rule (#5668).
         */
        public @Nullable PersonDataSelection stillErases(PersonDataSelection selection, boolean receipt) {
            if (!stable) return selection;
            if (receipt) return reapplies ? selection : null;
            return selection.unerased().isEmpty() ? selection : new PersonDataSelection(selection.unerased());
        }
    }

    sealed interface Search {}

    /**
     * The person with what the module knows more about them. Work adds the sources that name the person, and Reviews
     * then the jobs and the results whose evidence contains them. No other module is asked.
     */
    record Sources(PersonScope person) implements Search {}

    /** The row keys of the person in one store. */
    record Rows(String store, PersonScope scope) implements Search {}

    /** The rows of one store that still hold something of the person after its step. */
    record Left(String store, PersonScope scope) implements Search {}

    /** The copies outside Hephaestus that the selected rows name. */
    record OutsideCopies(String store, PersonDataSelection selection) implements Search {}

    /** How the removals stand that a store with {@link Policy#removesOutside} asked for. */
    record OutsideRemovals(String store, PersonDataSelection selection, PersonScope scope) implements Search {}

    sealed interface Found {}

    record Person(PersonScope scope) implements Found {}

    record Selected(PersonDataSelection selection) implements Found {}

    record Copies(List<ExternalDelivery> copies) implements Found {}

    record RemovalStates(List<ExternalRemoval> removals) implements Found {}

    sealed interface Removal {}

    /**
     * Stops the admitted writers of a store before any step runs.
     *
     * @param record takes the removals of a store with {@link Policy#removesOutside}, in the transaction that asks for
     *     them
     */
    record Prepare(
            String store, PersonDataSelection selection, PersonScope scope, Consumer<List<ExternalRemoval>> record)
            implements Removal {}

    /** Locks the workspace rows of a store with {@link Policy#locksWorkspaces}. */
    record LockWorkspaces(String store, PersonDataSelection selection, PersonScope scope) implements Removal {}

    /**
     * The step of one store.
     *
     * @param settled says, for a store with {@link Policy#removesOutside}, whether its removals let the step run
     */
    record EraseRows(
            String store,
            PersonDataSelection selection,
            PersonScope scope,
            Function<List<ExternalRemoval>, Result> settled)
            implements Removal {}

    /**
     * The actions of the account and the notices to it. The purge of an account takes them before every other reference.
     */
    record EraseActions(long accountId) implements Removal {}

    /**
     * Everything else that the module keeps for an account. An account stays as a tombstone, so no foreign key deletes
     * these rows. Each module joins the one transaction that ends the account, and a failure rolls all of it back.
     */
    record EraseReferences(long accountId) implements Removal {}

    sealed interface Result {}

    /** @param count the rows, for the receipt */
    record Done(long count) implements Result {}

    record Waits(Duration checkAgain) implements Result {}

    record NeedsAdmin() implements Result {}

    sealed interface ExportRequest permits Current, Frozen {}

    record Current(long accountId) implements ExportRequest {}

    /** The original scope and the visible keys of this module alone. */
    record Frozen(PersonScope scope, Map<String, PersonDataSelection> selections) implements ExportRequest {
        public Frozen {
            selections = Map.copyOf(selections);
        }
    }

    /** Fields of the portable file in wire order. Access requests use the stable store names instead. */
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
        CONVERSATION_MESSAGES,
        FEEDBACK_RECEIVED,
        FEEDBACK_RESPONSES,
        PERSONAL_GOAL,
        PERSONAL_GOAL_WORKSPACE,
        SLACK_PERSONAL_CONTEXT,
        CAPTURED_WORK,
        BOARD_REVIEW_OBSERVATIONS,
        MENTORING_PLAN_MILESTONES;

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
