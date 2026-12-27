package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.SelectedRepository;
import de.tum.cit.aet.hephaestus.connections.provider.BootstrapOwner;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.FirstSourceRules;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceProvidersDTO.AvailableWorkspaceProviderDTO;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Starts a workspace from a token. It asks the same check of the tool as a new token of a connection. */
@Component
class WorkspaceTokens {
    private final Map<IntegrationKind, FirstSourceRules> rules;
    private final TokenChecks checks;
    private final ConnectionProvisioning connect;

    WorkspaceTokens(List<FirstSourceRules> rules, TokenChecks checks, ConnectionProvisioning connect) {
        this.rules = rules.stream().collect(Collectors.toUnmodifiableMap(FirstSourceRules::kind, Function.identity()));
        this.checks = checks;
        this.connect = connect;
    }

    boolean canStartWorkspace(IntegrationKind tool) {
        return rules.containsKey(tool);
    }

    /** The tools that a new workspace can start with now, in a stable order. */
    List<AvailableWorkspaceProviderDTO> available() {
        return rules.values().stream()
                .sorted(Comparator.comparing(FirstSourceRules::kind))
                .flatMap(tool -> tool
                        .setupUrl()
                        .filter(url -> !url.isBlank())
                        .map(url -> new AvailableWorkspaceProviderDTO(tool.kind(), url))
                        .stream())
                .toList();
    }

    boolean choosesRepositories(IntegrationKind tool) {
        return rulesOf(tool).choosesRepositories();
    }

    boolean findsAccountById(IntegrationKind tool) {
        return rulesOf(tool).findsAccountById();
    }

    void requireLinkedPerson(IntegrationKind tool, @Nullable String serverUrl) {
        rulesOf(tool).requireLinkedPerson(serverUrl);
    }

    Confirmed confirm(Request request) {
        FirstSourceRules tool = rulesOf(request.tool());
        String serverUrl = tool.serverUrl(request.serverUrl());
        Set<Long> chosen = request.repositoryIds();
        var confirmed = checks.requireConfirmed(
                request.tool(),
                new Question(
                        serverUrl,
                        request.token(),
                        request.accountId() == null ? null : request.accountId().toString(),
                        request.account(),
                        List.of(),
                        chosen == null ? Set.of() : chosen),
                "created no workspace");
        var account = Objects.requireNonNull(confirmed.account(), "The check of a named account confirms the account");
        return new Confirmed(
                serverUrl,
                account.name(),
                account.type(),
                tool.choosesRepositories()
                        ? new Choice(
                                chosen == null,
                                confirmed.chosen().stream()
                                        .map(repository ->
                                                new SelectedRepository(repository.nativeId(), repository.fullPath()))
                                        .toList())
                        : null,
                new ConfirmedToken(connect, confirmed.config(), account.name(), request.token()));
    }

    BootstrapOwner findOwner(Request request) {
        FirstSourceRules tool = rulesOf(request.tool());
        return tool.findOwner(tool.serverUrl(request.serverUrl()), request.token(), request.account());
    }

    Optional<SelectedRepository> findRepository(Request request, String nameWithOwner) {
        FirstSourceRules tool = rulesOf(request.tool());
        return tool.findRepository(tool.serverUrl(request.serverUrl()), request.token(), nameWithOwner);
    }

    private FirstSourceRules rulesOf(IntegrationKind tool) {
        FirstSourceRules found = rules.get(tool);
        if (found == null) throw new IllegalArgumentException(tool + " cannot start a workspace");
        return found;
    }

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

    record Choice(boolean all, List<SelectedRepository> repositories) {}

    /**
     * A source that the tool confirmed.
     *
     * @param account the login or path of the account
     * @param selection what the workspace follows, or {@code null} if the tool knows no such choice
     * @param connection connects a workspace to exactly what the tool confirmed
     */
    record Confirmed(
            String serverUrl,
            String account,
            AccountType accountType,
            @Nullable Choice selection,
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

    /** The token with the account that the tool confirmed for it, so nothing else can be connected with it. */
    private record ConfirmedToken(ConnectionProvisioning connect, ConnectionConfig config, String account, String token)
            implements Attachment {
        @Override
        public void attach(long workspaceId) {
            // On its own, the connection would stay when the workspace is rolled back.
            if (!TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new IllegalStateException(
                        "A first source connects in the transaction that creates the workspace");
            }
            connect.withToken(workspaceId, config, account, token, "create-workspace-" + workspaceId);
        }

        @Override
        public String toString() {
            return "ConfirmedToken[config=" + config + ", account=" + account + ", token=***]";
        }
    }
}
