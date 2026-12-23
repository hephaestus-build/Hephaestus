package de.tum.cit.aet.hephaestus.connections.provider.github.connection;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.TokenCheck;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubRestApi;
import de.tum.cit.aet.hephaestus.platform.http.WebClientConnectors;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * GitHub must accept the token. For a new workspace, it must also have the named account. For a connection, it must
 * name the account of the token, and the token must read at least one monitored repository. One is enough: a repository
 * that was deleted or made private to others would otherwise block every token, and sync reports each repository that it
 * cannot read.
 *
 * <p>The requests do not use the circuit breaker. The stored token may have opened it, and a replacement is the way out
 * of that. A permit whose result nobody reports would block sync.
 */
@Component
class GitHubTokenCheck implements TokenCheck {
    private static final Logger log = LoggerFactory.getLogger(GitHubTokenCheck.class);

    /** The only server that sync reads. A token for another one is never sent to it. */
    static final String SERVER_URL = "https://github.com";

    private static final Answer UNANSWERED = new Answer.Unanswered("GitHub did not confirm this token");

    /** For all requests of one check, because an admin waits for the answer. */
    private static final Duration LIMIT = Duration.ofSeconds(20);

    /** So that a workspace with several hundred repositories gets its answer in that time. */
    static final int READS_AT_ONCE = 8;

    private final WebClient github;
    private final Duration limit;

    @Autowired
    GitHubTokenCheck(WebClient.Builder webClients) {
        this(webClients, LIMIT);
    }

    GitHubTokenCheck(WebClient.Builder webClients, Duration limit) {
        this.limit = limit;
        this.github = webClients
                .clientConnector(WebClientConnectors.systemDns())
                .baseUrl(GitHubRestApi.BASE_URL)
                .defaultHeader(HttpHeaders.ACCEPT, "application/vnd.github+json")
                .defaultHeaders(GitHubRestApi::setVersion)
                .build();
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public Answer check(Question question) {
        if (ScmOrigin.serverUrl(question.serverUrl()).filter(SERVER_URL::equals).isEmpty()) {
            return new Answer.Refused(
                    "This workspace uses a GitHub server other than github.com. Hephaestus cannot check a token for it.");
        }
        String token = question.token();
        String named = question.accountName();
        if (named != null) return accountCalled(named, token);
        List<Reading> readings;
        try {
            readings = get("/user", token)
                    .bodyToMono(Account.class)
                    .filter(account -> account.id() > 0)
                    .switchIfEmpty(Mono.error(() -> new IllegalStateException("GitHub named no account")))
                    .thenMany(Flux.fromIterable(question.monitored()).flatMap(id -> read(token, id), READS_AT_ONCE))
                    .takeUntil(Reading.READS::equals)
                    .collectList()
                    .block(limit);
        } catch (RuntimeException failure) {
            return withoutAccount(
                    failure, "GitHub names no account for this token. Use a personal access token.", null);
        }
        if (readings == null) return UNANSWERED;
        if (question.monitored().isEmpty() || readings.contains(Reading.READS)) {
            return new Answer.Confirmed(new GitHubPatConfig(null));
        }
        if (readings.contains(Reading.UNANSWERED)) return UNANSWERED;
        return new Answer.Refused("This token reads none of the repositories of this workspace. Give it access to them."
                + " If the organization uses single sign-on, authorize the token for the organization on GitHub.");
    }

    /** GitHub refuses a bad token on every read, so one read confirms the token and names the account. */
    private Answer accountCalled(String login, String token) {
        Account account;
        try {
            account = get("/users/{login}", token, login)
                    .bodyToMono(Account.class)
                    .block(limit);
        } catch (RuntimeException failure) {
            return withoutAccount(
                    failure,
                    "GitHub does not let this token read " + login + ". Check the permissions of the token. If the"
                            + " organization uses single sign-on, authorize the token for it on GitHub. Then try again in"
                            + " a few minutes.",
                    "GitHub has no organization or person with the name " + login + ". Check the name.");
        }
        if (account == null || account.id() <= 0 || account.type() == null) return UNANSWERED;
        // GitHub's own type. A person stored as an organization would keep their name after their erasure.
        AccountType type = "Organization".equals(account.type()) ? AccountType.ORG : AccountType.USER;
        return new Answer.Confirmed(new GitHubPatConfig(null), new TokenCheck.Account(login, type), List.of());
    }

    /**
     * The ID, because GitHub follows the old name of a moved repository until another repository takes that name. A limit
     * or a refused token ends the check, also the reads that are on their way. Every other failure leaves only this
     * repository without an answer.
     */
    private Mono<Reading> read(String token, long id) {
        return get("/repositories/{id}", token, id)
                .bodyToMono(Repository.class)
                .map(repository -> repository.id() == id ? Reading.READS : Reading.UNANSWERED)
                .defaultIfEmpty(Reading.UNANSWERED)
                .onErrorResume(failure -> switch (replyTo(failure)) {
                    case ProviderReply.NotFound _, ProviderReply.Forbidden _ -> Mono.just(Reading.UNREADABLE);
                    case ProviderReply.AuthLost _, ProviderReply.Throttled _ -> Mono.error(failure);
                    default -> Mono.just(Reading.UNANSWERED);
                });
    }

    private WebClient.ResponseSpec get(String path, String token, Object... variables) {
        return github.get()
                .uri(path, variables)
                .headers(headers -> headers.setBearerAuth(token))
                .retrieve();
    }

    private static ProviderReply replyTo(Throwable failure) {
        WebClientResponseException refusal = ProviderReply.refusalOf(failure);
        return refusal == null
                ? new ProviderReply.Failed(failure.getClass().getSimpleName())
                : ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now());
    }

    /** For the read of the account, and for a limit or a refused token at a repository. */
    private static Answer withoutAccount(RuntimeException failure, String forbidden, @Nullable String notFound) {
        return switch (replyTo(failure)) {
            case ProviderReply.AuthLost _ ->
                new Answer.Refused("GitHub does not accept this token. Check that you copied all of it and that it has"
                        + " not expired.");
            case ProviderReply.Forbidden _ -> new Answer.Refused(forbidden);
            case ProviderReply.NotFound _ when notFound != null -> new Answer.Refused(notFound);
            case ProviderReply.Throttled limit ->
                new Answer.Unanswered("GitHub limits requests and did not confirm this token", limit);
            case ProviderReply reply -> {
                log.warn("GitHub token check failed: reply={}", reply);
                yield UNANSWERED;
            }
        };
    }

    private enum Reading {
        READS,
        UNREADABLE,
        UNANSWERED,
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Account(long id, @Nullable String type) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Repository(long id) {}
}
