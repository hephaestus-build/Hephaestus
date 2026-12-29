package de.tum.cit.aet.hephaestus.accounts.operator;

import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * The operator statement as stored.
 *
 * @param revision the value that a change names; null while no row exists
 */
record OperatorStatementState(
        @Nullable String name,
        @Nullable String statementUrl,
        boolean notEmployer,
        @Nullable String supportResources,
        @Nullable UUID revision) {

    /** The tag while no row exists. No revision has this form. */
    private static final String NO_ROW = "none";

    static final OperatorStatementState WITHOUT_ROW = new OperatorStatementState(null, null, false, null, null);

    String tag() {
        return revision == null ? NO_ROW : revision.toString();
    }

    boolean says(
            @Nullable String name,
            @Nullable String statementUrl,
            boolean notEmployer,
            @Nullable String supportResources) {
        return Objects.equals(this.name, name)
                && Objects.equals(this.statementUrl, statementUrl)
                && this.notEmployer == notEmployer
                && Objects.equals(this.supportResources, supportResources);
    }
}
