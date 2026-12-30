package de.tum.cit.aet.hephaestus.connections.integrations;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** What a tool demands before a new workspace reads from it, and who owns it. Each tool that can start a workspace has one. */
public interface FirstSourceRules {
    IntegrationKind kind();

    /**
     * The addresses that the setup page shows and opens, one for each server of the tool, the usual one first. Empty when
     * this instance turns the tool off or lacks a setting that the setup needs. An address is blank when the operator
     * left it blank.
     */
    List<String> setupUrls();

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
