package de.tum.cit.aet.hephaestus.workspaces.spi;

import org.jspecify.annotations.Nullable;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.util.List;

/** Team workspaces that start with a token. Each write joins the transaction of its caller. */
public interface NewWorkspaces {
    /** Enforces the passkey policy before the tool call. */
    void requireCreationPasskey();

    /** Checks the owner again under the copy fence, before the first write. */
    long createForPerson(String slug, String name, @Nullable String login, @Nullable AccountType type, long owner);

    long createDefault(String login, String fallbackSlug, String name, AccountType type, long ownerUserId);

    List<Long> matching(String login);

    void addAdmin(long workspaceId, long userId);

    /** Adds the person to the workspace with this slug, or to any team workspace if there is none. */
    void addAdminToDefault(String login, long userId);
}
