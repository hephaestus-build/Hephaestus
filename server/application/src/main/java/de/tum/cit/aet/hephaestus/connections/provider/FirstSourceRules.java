package de.tum.cit.aet.hephaestus.connections.provider;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import org.jspecify.annotations.Nullable;

/** What a tool demands before a new workspace reads from it. Each tool that can start a workspace has one. */
public interface FirstSourceRules {
    IntegrationKind kind();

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
}
