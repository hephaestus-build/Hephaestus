package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import org.jspecify.annotations.Nullable;

/** Team workspaces that start with or without a source account. Each write joins the transaction of its caller. */
public interface NewWorkspaces {
    /** Enforces the passkey policy before the tool call. */
    void requireCreationPasskey();

    /** Checks the owner again under the copy fence, before the first write. */
    long createForPerson(String slug, String name, @Nullable String login, @Nullable AccountType type, long owner);
}
