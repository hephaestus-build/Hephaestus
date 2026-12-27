package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.SelectedRepository;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** What a tool demands before a new workspace reads from it, and who owns it. Each tool that can start a workspace has one. */
public interface FirstSourceRules {
    IntegrationKind kind();

    /**
     * The address that the setup page shows and opens. Empty when this instance turns the tool off or lacks a setting
     * that the setup needs. Blank when the operator left the address of the server blank.
     */
    Optional<String> setupUrl();

    /**
     * The server that the token of a new workspace is sent to.
     *
     * @param requested the server that the person named, or null for the usual one of the tool
     * @throws org.springframework.web.server.ResponseStatusException if Hephaestus does not read from that server
     */
    String serverUrl(@Nullable String requested);

    /**
     * Refuses the request unless the signed-in person has linked their account at the tool. It asks the tool nothing.
     *
     * @param requested as in {@link #serverUrl}
     */
    void requireLinkedPerson(@Nullable String requested);

    /** Whether the {@link TokenCheck} of the tool finds a named account by its ID. */
    boolean findsAccountById();

    /** Whether a new workspace can follow only some repositories of its account. */
    boolean choosesRepositories();

    /**
     * Asks the tool who owns the first workspace of a server.
     *
     * @param serverUrl the server that {@link #serverUrl} answered
     * @param account the login or path of the account that the workspace follows
     */
    BootstrapOwner findOwner(String serverUrl, String token, String account);

    /** Asks the tool for a repository by its path. */
    default Optional<SelectedRepository> findRepository(String serverUrl, String token, String nameWithOwner) {
        throw new IllegalArgumentException("A " + kind() + " workspace starts with its whole account");
    }
}
