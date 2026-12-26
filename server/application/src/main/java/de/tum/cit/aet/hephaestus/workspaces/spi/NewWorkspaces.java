package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.util.List;

/** Team workspaces that start with a token. Each write joins the transaction that connects the workspace. */
public interface NewWorkspaces {
    /** Checks access before the tool call. */
    void requireCreationAllowed();

    /** Checks the owner again under the copy fence, before the first write. */
    long createForPerson(String slug, String name, String login, AccountType type, long owner);

    long createDefault(String login, String fallbackSlug, String name, AccountType type, long ownerUserId);

    List<Long> matching(String login);

    void addAdmin(long workspaceId, long userId);

    void addAdminToDefault(String login, long userId);
}
