package de.tum.cit.aet.hephaestus.connections.scm.github.connect;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectWorkspace;
import de.tum.cit.aet.hephaestus.connections.api.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig.GitHubPatConfig;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.http.WebClientConnectors;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.CurrentAccountUsers;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.server.ResponseStatusException;

/**
 * An organization or a person on github.com, read with a token. The GitHub App does not come this way: an installation
 * creates its workspace itself.
 */
@Component
class GitHubFirstSource implements FirstSource {
    /** The only server that sync reads. A token for another one is never sent to it. */
    private static final String SERVER_URL = "https://github.com";

    /** Every token connection of GitHub has this instance key. */
    private static final String TOKEN_INSTANCE = "pat";

    private final CurrentAccountUsers accounts;
    private final ConnectWorkspace connect;
    private final WebClient github;

    GitHubFirstSource(CurrentAccountUsers accounts, ConnectWorkspace connect, WebClient.Builder webClients) {
        this.accounts = accounts;
        this.connect = connect;
        this.github = webClients
                .clientConnector(WebClientConnectors.systemDns())
                .baseUrl("https://api.github.com")
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .defaultHeader("X-GitHub-Api-Version", "2022-11-28")
                .build();
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public void requireLinkedPerson(@Nullable String serverUrl) {
        // The link proves the person. Sign-in records it, while only a sync mirrors the actor.
        if (accounts.providerLinks(IdentityProviderType.GITHUB.name()).isEmpty()) {
            throw new AccessForbiddenException("Connect your GitHub account before you create a GitHub workspace.");
        }
    }

    @Override
    public Confirmed confirm(Request request) {
        String serverUrl = request.serverUrl();
        if (serverUrl != null
                && !serverUrl.isBlank()
                && ScmOrigin.serverUrl(serverUrl).filter(SERVER_URL::equals).isEmpty()) {
            throw refused("Hephaestus reads GitHub only from " + SERVER_URL + ". Use that server address.");
        }
        Account account = read(request.account(), request.token());
        return new Confirmed(
                SERVER_URL,
                request.account(),
                account.id(),
                // GitHub's own type. A person stored as an organization would keep their name after their erasure.
                "Organization".equals(account.type()) ? AccountType.ORG : AccountType.USER,
                null,
                List.of());
    }

    /** GitHub refuses a bad token on every read, so one read confirms the token and names the account. */
    @SuppressWarnings("PMD.PreserveStackTrace") // The reason names what GitHub refused. The cause can quote its answer.
    private Account read(String login, String token) {
        Account account;
        try {
            account = github.get()
                    .uri("/users/{login}", login)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .bodyToMono(Account.class)
                    .block(WebClientConnectors.READ_TIMEOUT);
        } catch (RuntimeException failure) {
            var refusal = ProviderReply.refusalOf(failure);
            if (refusal == null) throw unavailable(failure);
            throw switch (ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now())) {
                case ProviderReply.AuthLost _ ->
                    refused("GitHub does not accept this token. Check that you copied all of it and that it has not"
                            + " expired.");
                case ProviderReply.NotFound _ ->
                    refused("GitHub has no organization or person with the name " + login + ". Check the name.");
                default -> unavailable(failure);
            };
        }
        if (account == null || account.id() <= 0 || account.type() == null) throw unavailable(null);
        return account;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void attach(long workspaceId, Confirmed source, String token) {
        connect.withToken(
                workspaceId,
                TOKEN_INSTANCE,
                new GitHubPatConfig(source.account(), null),
                source.account(),
                token,
                "create-workspace-" + workspaceId);
    }

    private static ResponseStatusException refused(String reason) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, reason);
    }

    private static ResponseStatusException unavailable(@Nullable RuntimeException cause) {
        return new ResponseStatusException(
                HttpStatus.BAD_GATEWAY,
                "GitHub did not confirm this token, so Hephaestus created no workspace. Try again in a moment.",
                cause);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Account(long id, @Nullable String type) {}
}
