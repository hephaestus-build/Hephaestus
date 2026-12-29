package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.AccountType;

/** Team workspaces that start with a token. Each write joins the transaction of its caller. */
public interface NewWorkspaces {
    /** Enforces the passkey policy before the tool call. */
    void requireCreationPasskey();

    /** Checks the owner again under the copy fence, before the first write. */
    long createForPerson(String slug, String name, String login, AccountType type, long owner);
}
