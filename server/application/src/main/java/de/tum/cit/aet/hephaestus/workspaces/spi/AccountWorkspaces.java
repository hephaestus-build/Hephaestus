package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * The workspace of an account at a provider that installed our app: which one it is, a new one, its name, and its
 * closing after the app was removed. A command that changes an existing workspace locks its row, and all but
 * {@link #renameAccount} need the caller's transaction. The pause of a provider is not here: {@link WorkspaceRoots} has
 * it.
 *
 * <p>A closed workspace is suspended and keeps its data. It reopens when the same account installs the app again:
 * {@link #lockForOrganization} does that for an organization, and {@link #reopen} for a personal account.
 */
public interface AccountWorkspaces {
    /** Whether the organization filter of the instance lets the account have a workspace without a person's decision. */
    boolean allows(String accountLogin);

    /** The workspace as it is now, without a lock. */
    Optional<State> find(long workspaceId);

    /** The one workspace that binds the organization, without a lock and without reopening it. */
    Optional<State> findForOrganization(long organizationId);

    /**
     * The one workspace that binds the organization, locked, for a new installation on the organization. A workspace
     * that an earlier uninstall closed reopens; an admin or provider pause stays. While an owner's deletion runs, the
     * workspace does not reopen.
     */
    Optional<State> lockForOrganization(long organizationId);

    /**
     * Creates the workspace of the account. The person of a personal account becomes its owner. A person whose data
     * Hephaestus may not process gets the workspace, but not the ownership.
     *
     * @param fallbackSlug the slug if another workspace has the one of the login
     * @param ownerAccountId the owner, if a person decided on the workspace; it comes before {@code person}
     * @param person the person of a personal account; null for an organization, which has no human owner
     * @return the id of the workspace
     */
    long create(
            String accountLogin,
            AccountType type,
            String fallbackSlug,
            @Nullable Long ownerAccountId,
            @Nullable PersonIdentity person);

    /** The provider reports the name of the account. Null or blank keeps the name. */
    void renameAccount(long workspaceId, @Nullable String accountLogin);

    /**
     * Pauses the workspace because the app that it used was uninstalled. Nothing is erased.
     *
     * @return whether the status changed
     * @throws de.tum.cit.aet.hephaestus.workspaces.exception.WorkspaceLifecycleViolationException if the workspace is purged
     */
    boolean close(long workspaceId);

    /**
     * Ends the closing, because a new installation asks for the workspace. An admin or provider pause stays, and a
     * workspace that is not closed stays as it is.
     */
    void reopen(long workspaceId);

    /**
     * @param closed whether the uninstall of the app closed the workspace, until the app is installed again
     * @param beingDeleted whether an owner deleted the workspace and the deletion has not ended. It also ends each
     *     connection made since.
     */
    record State(long id, boolean purged, boolean closed, boolean beingDeleted) {}
}
