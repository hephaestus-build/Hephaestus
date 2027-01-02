package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import java.util.Set;

/**
 * What the admins of a workspace set here about the accounts of a tool. The tool does not know of it. The keys are
 * those of {@link PlaceReader}. The caller proves that the admin sees the account.
 */
public interface AccountSettings {
    /** The accounts that an admin marked as automated. An account that the tool itself calls a bot is not in the answer. */
    Set<String> automatedAccounts(long workspaceId);

    /** Returns false for an account that cannot be marked. */
    boolean markAutomated(long workspaceId, String accountKey, boolean automated);

    /** Hides the person of an account that no current member linked. Returns false if there is nobody to hide. */
    boolean hideAccount(long workspaceId, String accountKey, boolean hidden);

    /** Shows a hidden person who is not a current member again, by their Hephaestus account. */
    void showPerson(long workspaceId, long accountId);
}
