package de.tum.cit.aet.hephaestus.workspaces.spi;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * The tool that a new workspace reads its work from. The creation names the tool in its request and never asks which
 * one it has.
 */
public interface FirstSource {
    /**
     * Whether {@link #confirm} reads {@link Request#accountId} for this tool. The creation refuses an ID for one that
     * does not.
     *
     * @throws IllegalArgumentException if the tool cannot start a workspace
     */
    boolean findsAccountById(IntegrationKind tool);

    /**
     * Refuses the request unless the signed-in person has linked their account at the tool, because the link proves who
     * the owner is. It asks the tool nothing. The start of the server has no signed-in person and does not call it.
     *
     * @param serverUrl as in {@link Request}
     * @throws IllegalArgumentException if the tool cannot start a workspace
     */
    void requireLinkedPerson(IntegrationKind tool, @Nullable String serverUrl);

    /**
     * Asks the tool whether it accepts the token and has the account. Every new workspace with a token comes this way,
     * from a person and from the start of the server. It proves only of the chosen repositories that the token reads
     * them. No transaction may be open while the tool answers, and it writes nothing.
     *
     * @throws org.springframework.web.ErrorResponseException if the tool refuses the request, or does not answer
     * @throws IllegalArgumentException if the tool cannot start a workspace
     */
    Confirmed confirm(Request request);

    /**
     * @param account the login or path of the account, as the person or the settings of the server name it
     * @param accountId the tool's ID of the account, if the person chose the account from a list of the tool. It decides,
     *     because the name can belong to another account since then
     * @param serverUrl the server that the person named, or {@code null} for the usual one of the tool
     * @param repositoryIds the repositories to follow, or {@code null} to leave the choice to the tool
     */
    record Request(
            IntegrationKind tool,
            String account,
            @Nullable Long accountId,
            @Nullable String serverUrl,
            String token,
            @Nullable Set<Long> repositoryIds) {
        @Override
        public String toString() {
            return "Request[tool=" + tool + ", account=" + account + ", serverUrl=" + serverUrl + "]";
        }
    }

    /**
     * A source that the tool confirmed.
     *
     * @param account the login or path of the account
     * @param selection what the workspace follows, or {@code null} if the tool knows no such choice
     * @param repositories the chosen repositories, empty if the workspace follows its whole account
     * @param connection connects a workspace to exactly what the tool confirmed
     */
    record Confirmed(
            String serverUrl,
            String account,
            AccountType accountType,
            @Nullable RepositorySelection selection,
            List<Repository> repositories,
            Attachment connection) {
        /** Connects the new workspace, in the transaction that creates it. It asks the tool nothing. */
        public void attach(long workspaceId) {
            connection.attach(workspaceId);
        }
    }

    @FunctionalInterface
    interface Attachment {
        void attach(long workspaceId);
    }

    /** A repository by the ID and path that the tool reports. */
    record Repository(long nativeId, String nameWithOwner) {}
}
