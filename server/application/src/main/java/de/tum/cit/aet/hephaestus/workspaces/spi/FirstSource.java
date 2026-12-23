package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The tool that a new workspace reads its work from. Each tool that can start a workspace has one implementation, so
 * the creation never asks which tool it has.
 */
public interface FirstSource {
    IntegrationKind kind();

    /** Whether {@link #confirm} reads {@link Request#accountId}. The creation refuses an ID for a tool that does not. */
    boolean findsAccountById();

    /**
     * Refuses the request unless the signed-in person has linked their account at the tool, because the link proves who
     * the owner is. It asks the tool nothing. The start of the server has no signed-in person and does not call it.
     *
     * @param serverUrl as in {@link Request}
     */
    void requireLinkedPerson(@Nullable String serverUrl);

    /**
     * Asks the tool whether it accepts the token and has the account. Every new workspace with a token comes this way,
     * from a person and from the start of the server. It does not prove which repositories the token can read. No
     * transaction may be open while the tool answers, and it writes nothing.
     *
     * @throws org.springframework.web.server.ResponseStatusException if the tool refuses the request, or does not answer
     */
    Confirmed confirm(Request request);

    /** Connects the new workspace to the confirmed source, in the transaction that creates it. It asks the tool nothing. */
    void attach(long workspaceId, Confirmed source, String token);

    /**
     * @param account the login or path of the account, as the person or the settings of the server name it
     * @param accountId the tool's ID of the account, if the person chose the account from a list of the tool. It decides,
     *     because the name can belong to another account since then
     * @param serverUrl the server that the person named, or {@code null} for the usual one of the tool
     * @param repositoryIds the repositories to follow, or {@code null} to leave the choice to the tool
     */
    record Request(
            String account,
            @Nullable Long accountId,
            @Nullable String serverUrl,
            String token,
            @Nullable Set<Long> repositoryIds) {
        @Override
        public String toString() {
            return "Request[account=" + account + ", serverUrl=" + serverUrl + "]";
        }
    }

    /**
     * A source that the tool confirmed.
     *
     * @param account the login or path of the account
     * @param accountId the tool's ID of the account
     * @param selection what the workspace follows, or {@code null} if the tool knows no such choice
     * @param repositories the chosen repositories, empty if the workspace follows its whole account
     */
    record Confirmed(
            String serverUrl,
            String account,
            long accountId,
            AccountType accountType,
            @Nullable RepositorySelection selection,
            List<Repository> repositories) {}

    /** A repository by the ID and path that the tool reports. */
    record Repository(long nativeId, String nameWithOwner) {}
}
