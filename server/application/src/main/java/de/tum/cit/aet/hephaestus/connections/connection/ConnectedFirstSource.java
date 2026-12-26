package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.FirstSourceRules;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck.Question;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.LongConsumer;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Starts a workspace from a token. It asks the same check of the tool as a new token of a connection. */
@Component
class ConnectedFirstSource implements FirstSource {
    private final Map<IntegrationKind, FirstSourceRules> rules;
    private final TokenChecks checks;
    private final ConnectedRepositories followed;
    private final ConnectionProvisioning connect;

    ConnectedFirstSource(
            List<FirstSourceRules> rules,
            TokenChecks checks,
            ConnectedRepositories followed,
            ConnectionProvisioning connect) {
        this.rules = rules.stream().collect(Collectors.toUnmodifiableMap(FirstSourceRules::kind, Function.identity()));
        this.checks = checks;
        this.followed = followed;
        this.connect = connect;
    }

    @Override
    public boolean canStartWorkspace(IntegrationKind tool) {
        return rules.containsKey(tool);
    }

    @Override
    public boolean choosesRepositories(IntegrationKind tool) {
        return rulesOf(tool).choosesRepositories();
    }

    @Override
    public boolean findsAccountById(IntegrationKind tool) {
        return rulesOf(tool).findsAccountById();
    }

    @Override
    public void requireLinkedPerson(IntegrationKind tool, @Nullable String serverUrl) {
        rulesOf(tool).requireLinkedPerson(serverUrl);
    }

    @Override
    public Confirmed confirm(Request request) {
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
        List<Repository> first = confirmed.chosen().stream()
                .map(repository -> new Repository(repository.nativeId(), repository.fullPath()))
                .toList();
        LongConsumer follow = tool.choosesRepositories()
                ? workspaceId -> followed.followFirst(workspaceId, chosen == null, first)
                : workspaceId -> {};
        return new Confirmed(
                serverUrl,
                account.name(),
                account.type(),
                new ConfirmedToken(follow, connect, confirmed.config(), account.name(), request.token()));
    }

    @Override
    public Owner findOwner(Request request) {
        FirstSourceRules tool = rulesOf(request.tool());
        return tool.findOwner(tool.serverUrl(request.serverUrl()), request.token(), request.account());
    }

    @Override
    public Optional<Repository> findRepository(Request request, String nameWithOwner) {
        FirstSourceRules tool = rulesOf(request.tool());
        return tool.findRepository(tool.serverUrl(request.serverUrl()), request.token(), nameWithOwner);
    }

    private FirstSourceRules rulesOf(IntegrationKind tool) {
        FirstSourceRules found = rules.get(tool);
        if (found == null) throw new IllegalArgumentException(tool + " cannot start a workspace");
        return found;
    }

    /**
     * The token with the account that the tool confirmed for it, so nothing else can be connected with it.
     *
     * @param follow stores the confirmed choice of repositories. It does nothing for a tool without that choice
     */
    private record ConfirmedToken(
            LongConsumer follow, ConnectionProvisioning connect, ConnectionConfig config, String account, String token)
            implements Attachment {
        @Override
        public void attach(long workspaceId) {
            // On its own, each write would stay when the workspace is rolled back.
            if (!TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new IllegalStateException(
                        "A first source connects in the transaction that creates the workspace");
            }
            follow.accept(workspaceId);
            connect.withToken(workspaceId, config, account, token, "create-workspace-" + workspaceId);
        }

        @Override
        public String toString() {
            return "ConfirmedToken[config=" + config + ", account=" + account + ", token=***]";
        }
    }
}
