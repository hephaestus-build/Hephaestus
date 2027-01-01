package de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.TokenCheck;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubClient;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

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

    private static final String NO_REPOSITORY =
            "This token reads none of the repositories of this workspace. Give it access to them. If the organization"
                    + " uses single sign-on, authorize the token for the organization on GitHub.";

    /** For all requests of one check, because an admin waits for the answer. */
    private static final Duration LIMIT = Duration.ofSeconds(20);

    /** So that a workspace with several hundred repositories gets its answer in that time. */
    static final int READS_AT_ONCE = 8;

    private final GitHubClient calls;
    private final Duration limit;

    @Autowired
    GitHubTokenCheck(GitHubClient calls) {
        this(calls, LIMIT);
    }

    GitHubTokenCheck(GitHubClient calls, Duration limit) {
        this.calls = calls;
        this.limit = limit;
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
        GitHubCalls.Access github = calls.ofToken(question.token());
        String named = question.accountName();
        if (named != null) return account(question.accountId(), named, github);
        Instant end = Instant.now().plus(limit);
        try {
            Account account = github.read(limit, Account.class, "/user").getBody();
            if (account == null || account.id() <= 0) return UNANSWERED;
        } catch (RuntimeException failure) {
            return withoutAccount(
                    replyTo(failure), "GitHub names no account for this token. Use a personal access token.", null);
        }
        if (question.monitored().isEmpty()) return new Answer.Confirmed(new GitHubPatConfig(null));
        return reads(question.monitored(), github, end);
    }

    private Answer reads(List<Long> monitored, GitHubCalls.Access github, Instant end) {
        List<ProviderReply> replies;
        try {
            replies = Flux.fromIterable(monitored)
                    .flatMap(
                            id -> Mono.fromCallable(() -> read(github, id)).subscribeOn(Schedulers.boundedElastic()),
                            READS_AT_ONCE)
                    .takeUntil(GitHubTokenCheck::endsTheCheck)
                    .collectList()
                    .block(Duration.between(Instant.now(), end));
        } catch (IllegalStateException _) {
            log.warn("GitHub token check ran out of time: repositories={}", monitored.size());
            return UNANSWERED;
        }
        if (replies == null || replies.isEmpty()) return UNANSWERED;
        ProviderReply last = replies.getLast();
        if (last instanceof ProviderReply.Ok) return new Answer.Confirmed(new GitHubPatConfig(null));
        if (endsTheCheck(last)) return withoutAccount(last, NO_REPOSITORY, null);
        if (replies.stream().anyMatch(ProviderReply.Failed.class::isInstance)) return UNANSWERED;
        return new Answer.Refused(NO_REPOSITORY);
    }

    /**
     * GitHub refuses a bad token on every read, so one read confirms the token and names the account. The ID finds the
     * account under its present login. The old login can belong to somebody else since then.
     */
    private Answer account(@Nullable String id, String login, GitHubCalls.Access github) {
        Account account;
        try {
            account = (id == null
                            ? github.read(limit, Account.class, "/users/{login}", login)
                            : github.read(limit, Account.class, "/user/{id}", id))
                    .getBody();
        } catch (RuntimeException failure) {
            return withoutAccount(
                    replyTo(failure),
                    "GitHub does not let this token read " + login + ". Check the permissions of the token. If the"
                            + " organization uses single sign-on, authorize the token for it on GitHub. Then try again in"
                            + " a few minutes.",
                    id == null
                            ? "GitHub has no organization or person with the name " + login + ". Check the name."
                            : "GitHub no longer has the account " + login
                                    + " of this workspace, so this workspace cannot connect to it again.");
        }
        if (account == null || account.id() <= 0 || account.type() == null) return UNANSWERED;
        String present = id == null ? login : account.login();
        if (present == null || present.isBlank()) return UNANSWERED;
        // GitHub's own type. A person stored as an organization would keep their name after their erasure.
        AccountType type = "Organization".equals(account.type()) ? AccountType.ORG : AccountType.USER;
        return new Answer.Confirmed(
                new GitHubPatConfig(null, account.id()), new TokenCheck.Account(present, type), List.of());
    }

    /**
     * The ID, because GitHub follows the old name of a moved repository until another repository takes that name. It
     * throws nothing, because a read that was ended has nobody left to tell.
     */
    private ProviderReply read(GitHubCalls.Access github, long id) {
        try {
            Repository repository = github.read(limit, Repository.class, "/repositories/{id}", id)
                    .getBody();
            return repository != null && repository.id() == id
                    ? new ProviderReply.Ok()
                    : new ProviderReply.Failed("GitHub named no repository or another one");
        } catch (RuntimeException failure) {
            return replyTo(failure);
        }
    }

    /**
     * A repository that the token reads, a limit or a refused token ends the check, also the reads that are on their
     * way. Every other failure leaves only its own repository without an answer.
     */
    private static boolean endsTheCheck(ProviderReply reply) {
        return reply instanceof ProviderReply.Ok
                || reply instanceof ProviderReply.AuthLost
                || reply instanceof ProviderReply.Throttled;
    }

    private static ProviderReply replyTo(RuntimeException failure) {
        var limited = ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class);
        if (limited != null) return new ProviderReply.Throttled(limited.until());
        WebClientResponseException refusal = ProviderReply.refusalOf(failure);
        return refusal == null
                ? new ProviderReply.Failed(failure.getClass().getSimpleName())
                : ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now());
    }

    private static Answer withoutAccount(ProviderReply reply, String forbidden, @Nullable String notFound) {
        return switch (reply) {
            case ProviderReply.AuthLost _ ->
                new Answer.Refused("GitHub does not accept this token. Check that you copied all of it and that it has"
                        + " not expired.");
            case ProviderReply.Forbidden _ -> new Answer.Refused(forbidden);
            case ProviderReply.NotFound _ when notFound != null -> new Answer.Refused(notFound);
            case ProviderReply.Throttled wait ->
                new Answer.Unanswered("GitHub limits requests and did not confirm this token", wait);
            default -> {
                log.warn("GitHub token check failed: reply={}", reply);
                yield UNANSWERED;
            }
        };
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Account(
            long id, @Nullable String login, @Nullable String type) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Repository(long id) {}
}
