package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.InstanceToolsDTO.InstanceToolDTO;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySelection;
import de.tum.cit.aet.hephaestus.context.connections.contract.SelectedRepository;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy.ConnectInitiation.Disconnected;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.FirstSourceRules;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Checks tokens for new connections and reconnects before any write transaction. */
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

    /** The code hosts that a workspace can connect now, one entry for each server, in a stable order. */
    List<InstanceToolDTO> available() {
        return rules.values().stream()
                .sorted(Comparator.comparing(FirstSourceRules::kind))
                .flatMap(tool -> tool.setupUrls().stream()
                        .filter(url -> !url.isBlank())
                        .map(url -> new InstanceToolDTO(tool.kind(), url)))
                .toList();
    }

    CheckedConnect.Install install(IntegrationKind kind, Question question) {
        var confirmed = checks.requireConfirmed(kind, question, "connected nothing");
        return new CheckedConnect.Install(new BearerToken(question.token(), null), confirmed.config());
    }

    CheckedConnect.ReconnectSource reconnect(IntegrationKind kind, List<Disconnected> candidates, long id) {
        return checks.requireConfirmed(kind, candidates, id);
    }

    Confirmed confirmAdditional(Request request) {
        FirstSourceRules tool = rulesOf(request.tool());
        tool.requireLinkedPerson(request.serverUrl());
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
                "connected nothing");
        var account = Objects.requireNonNull(confirmed.account(), "The check of a named account confirms the account");
        return new Confirmed(
                serverUrl,
                account.name(),
                account.type(),
                tool.choosesRepositories()
                        ? new Choice(
                                chosen == null ? RepositorySelection.ALL : RepositorySelection.SELECTED,
                                confirmed.chosen().stream()
                                        .map(repository ->
                                                new SelectedRepository(repository.nativeId(), repository.fullPath()))
                                        .toList())
                        : null,
                new ConfirmedToken(connect, confirmed.config(), account.name(), request.token()));
    }

    private FirstSourceRules rulesOf(IntegrationKind tool) {
        FirstSourceRules found = rules.get(tool);
        if (found == null) throw new IllegalArgumentException(tool + " connects no account by its token");
        return found;
    }

    /**
     * @param account the login or path of the account, as the person names it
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

    record Choice(RepositorySelection mode, List<SelectedRepository> repositories) {}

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
        /** Attaches the source in the caller's transaction. It asks the tool nothing. */
        public long attach(long workspaceId) {
            return connection.attach(workspaceId);
        }
    }

    @FunctionalInterface
    interface Attachment {
        long attach(long workspaceId);
    }

    /** The token with the account that the tool confirmed for it, so nothing else can be connected with it. */
    private record ConfirmedToken(ConnectionProvisioning connect, ConnectionConfig config, String account, String token)
            implements Attachment {
        @Override
        public long attach(long workspaceId) {
            // On its own, the connection would stay when the workspace is rolled back.
            if (!TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new IllegalStateException("A source must connect in the caller's transaction");
            }
            return connect.addSource(workspaceId, config, account, token, "add-source-" + UUID.randomUUID());
        }

        @Override
        public String toString() {
            return "ConfirmedToken[config=" + config + ", account=" + account + ", token=***]";
        }
    }
}
