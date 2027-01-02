package de.tum.cit.aet.hephaestus.organizations.workspaces.contract;

/**
 * Where a model's work goes, derived from the one fact an admin declares: systems the organisation
 * runs itself, or a provider under terms the organisation accepted. Strictest first; {@code rank}
 * is the ordering a developer's {@link de.tum.cit.aet.hephaestus.accounts.account.domain.AiChoice} ceiling is compared
 * against, declared so reordering the constants cannot widen a ceiling. {@code UNDECLARED} sits outside every
 * ceiling, so it serves nobody's own scope: only the work of a team workspace.
 */
public enum DataHandlingTier {
    IN_HOUSE(0),
    CLOUD(1),
    UNDECLARED(2);

    /** {@code 0} is the strictest. */
    private final int rank;

    DataHandlingTier(int rank) {
        this.rank = rank;
    }

    public boolean isWithin(DataHandlingTier ceiling) {
        return this != UNDECLARED && rank <= ceiling.rank;
    }
}
