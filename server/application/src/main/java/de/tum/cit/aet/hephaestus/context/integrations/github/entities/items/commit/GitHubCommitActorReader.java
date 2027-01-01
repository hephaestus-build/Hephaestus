package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CommitIdentityStop;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CredentialGeneration;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.util.CommitUtils;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationNotFoundException;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.InstallationRefusedException;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.graphql.ResponseError;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.stereotype.Component;

/**
 * Asks GitHub which accounts the author, the committer and the co-authors of commits have. It stores nothing: the
 * commit identity job applies the answers ({@link GitHubCommitIdentityProvider}).
 */
@Component
@Slf4j
@RequiredArgsConstructor
public class GitHubCommitActorReader {

    private static final Duration GRAPHQL_TIMEOUT = Duration.ofSeconds(60);

    private static final Pattern COMMIT_ALIAS = Pattern.compile("commit\\d+");

    private static final String USER = "user { login databaseId name email avatarUrl url }";

    /** The author, the committer, and the co-authors of the trailers. GitHub returns at most 100 of them. */
    static final String ACTORS = "... on Commit { author { email " + USER + " } committer { email " + USER
            + " } authors(first: 100) { nodes { email " + USER + " } } }";

    private final GitHubGraphQlClientProvider graphQlClientProvider;

    /**
     * Reads every actor of the given commits, for callers that need GitHub's answer for an email. Each batch is one read
     * that {@link ProviderReply} classifies, so a throttle is never a miss, whatever form GitHub gives it.
     *
     * @return the actors per SHA, and what stopped the read before GitHub had its say about each commit; a SHA has no entry
     *     when GitHub gave no answer for that commit
     */
    CommitActors fetchCommitActors(
            String nameWithOwner, long scopeId, ConnectionFencingToken connection, List<String> shas) {
        Map<String, List<CommitActor>> actors = new HashMap<>();
        String[] parts = nameWithOwner.split("/", 2);
        if (parts.length != 2) {
            return new CommitActors(actors, null);
        }
        List<String> valid = GitHubCommitQuery.readable(shas);
        var credential = CredentialGeneration.of(connection);
        for (int start = 0; start < valid.size(); start += GitHubCommitQuery.BATCH_SIZE) {
            List<String> batch = valid.subList(start, Math.min(start + GitHubCommitQuery.BATCH_SIZE, valid.size()));
            ProviderReply reply;
            CommitIdentityStop stop;
            try {
                reply = readActors(
                        GitHubCommitQuery.of(parts[0], parts[1], batch, ACTORS), scopeId, connection, batch, actors);
                stop = CommitIdentityStop.after(reply, credential);
            } catch (RuntimeException failure) {
                reply = new ProviderReply.Failed(failure.getClass().getSimpleName());
                stop = ProviderReply.causeOf(failure, InstallationRefusedException.class) != null
                                || ProviderReply.causeOf(failure, InstallationNotFoundException.class) != null
                        ? CommitIdentityStop.credentialLost()
                        : CommitIdentityStop.after(failure, credential);
            }
            if (!(reply instanceof ProviderReply.Ok)) {
                log.warn(
                        "Stopped a commit actor read on the provider's reply: repo={}, reply={}, stop={}",
                        nameWithOwner,
                        reply.getClass().getSimpleName(),
                        stop == null ? null : stop.getClass().getSimpleName());
                return new CommitActors(actors, stop);
            }
        }
        return new CommitActors(actors, null);
    }

    /** One read of a batch, classified once. Answers of an {@code Ok} or a throttled reply go into {@code actors}. */
    private ProviderReply readActors(
            String queryString,
            long scopeId,
            ConnectionFencingToken connection,
            List<String> batch,
            Map<String, List<CommitActor>> actors) {
        var seen = new AtomicReference<ProviderReply.@Nullable Exchange>();
        var client = graphQlClientProvider.forConnection(scopeId, connection, GRAPHQL_TIMEOUT, seen::set);
        var response = client.document(queryString).execute().block();
        if (response == null) {
            return new ProviderReply.Failed(ProviderReply.FailureKind.SERVER, "no response");
        }
        var reply = ProviderReply.classify(
                ProviderReply.graphQlSignal(response, seen.get(), error -> commitAlias(error) != null), Instant.now());
        if (reply instanceof ProviderReply.Ok || reply instanceof ProviderReply.Throttled) {
            if (response.isValid()) extractActors(response, batch, actors, reply instanceof ProviderReply.Throttled);
        }
        return reply;
    }

    /**
     * The actors that GitHub gave per SHA, and what stopped the read. With a stop, a question without an answer is no miss.
     */
    record CommitActors(
            Map<String, List<CommitActor>> bySha, @Nullable CommitIdentityStop stop) {}

    /**
     * The actors of each commit of an answered batch. An error under one commit's alias spoils only that commit, for
     * example a SHA that GitHub no longer has. Under a throttle, which can cut a resolution short, only a named account
     * is an answer: a null user then says nothing.
     */
    private void extractActors(
            ClientGraphQlResponse response,
            List<String> batch,
            Map<String, List<CommitActor>> actors,
            boolean cutShort) {
        Set<String> spoiled = new HashSet<>();
        for (ResponseError error : response.getErrors()) {
            String alias = commitAlias(error);
            if (alias != null) spoiled.add(alias);
        }
        if (!spoiled.isEmpty()) {
            log.warn(
                    "Left commits without an actor answer on their GraphQL errors: commits={}, unanswered={}",
                    batch.size(),
                    spoiled.size());
        }
        for (int i = 0; i < batch.size(); i++) {
            if (spoiled.contains("commit" + i)) continue;
            // The value as GitHub sent it. The mapper of the client leaves out each null, and a null user is an answer.
            if (!(response.field("repository.commit" + i).getValue() instanceof Map<?, ?> commitData)) continue;
            List<Object> found = new ArrayList<>();
            found.add(commitData.get("author"));
            found.add(commitData.get("committer"));
            if (commitData.get("authors") instanceof Map<?, ?> authors
                    && authors.get("nodes") instanceof List<?> nodes) {
                found.addAll(nodes);
            }
            actors.put(
                    batch.get(i),
                    found.stream()
                            .<CommitActor>mapMulti((actor, sink) -> {
                                if (actor instanceof Map<?, ?> map && map.get("email") instanceof String email) {
                                    sink.accept(actorOf(email, map, cutShort));
                                }
                            })
                            .toList());
        }
    }

    /** The commit alias that an error's path names, {@code repository.commitN...}; null for an error of no commit. */
    private static @Nullable String commitAlias(ResponseError error) {
        List<Object> path = error.getParsedPath();
        if (path.size() < 2 || !"repository".equals(path.get(0))) return null;
        return path.get(1) instanceof String alias
                        && COMMIT_ALIAS.matcher(alias).matches()
                ? alias
                : null;
    }

    /**
     * Only an explicit {@code user: null} says that no account owns the email, and not under a throttle, which can cut
     * the resolution short. Anything unreadable is no answer.
     */
    private CommitActor actorOf(String email, Map<?, ?> actor, boolean cutShort) {
        if (actor.containsKey("user") && actor.get("user") == null) {
            return new CommitActor(email, null, !cutShort);
        }
        UserSnapshot snapshot = snapshotOf(actor);
        GitHubUserDTO user = snapshot == null ? null : snapshot.user();
        return new CommitActor(email, user, user != null);
    }

    @Nullable
    private UserSnapshot snapshotOf(@Nullable Object actor) {
        try {
            if (!(actor instanceof Map<?, ?> roleMap)) {
                return null;
            }
            Object userObj = roleMap.get("user");
            if (!(userObj instanceof Map<?, ?> userMap)) {
                return null;
            }
            String login = normalizeString(userMap.get("login"));
            if (login == null) {
                return null;
            }

            Long databaseId = toLong(userMap.get("databaseId"));
            GitHubUserDTO user = null;
            if (databaseId != null) {
                user = new GitHubUserDTO(
                        null,
                        databaseId,
                        login,
                        normalizeString(userMap.get("avatarUrl")),
                        normalizeString(userMap.get("url")),
                        normalizeString(userMap.get("name")),
                        normalizeString(userMap.get("email")),
                        inferUserType(login));
            }

            return new UserSnapshot(login, user);
        } catch (Exception e) {
            log.debug("Failed to extract actor login: error={}", e.getClass().getSimpleName());
            return null;
        }
    }

    private static @Nullable String normalizeString(@Nullable Object value) {
        return CommitUtils.normalizeString(value);
    }

    private static @Nullable Long toLong(@Nullable Object value) {
        if (value instanceof Number number) {
            return number.longValue();
        }
        if (value instanceof String s) {
            try {
                return Long.parseLong(s);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static ProviderUser.Type inferUserType(String login) {
        if (login != null && login.toLowerCase(Locale.ROOT).endsWith("[bot]")) {
            return ProviderUser.Type.BOT;
        }
        return ProviderUser.Type.USER;
    }

    private record UserSnapshot(String login, @Nullable GitHubUserDTO user) {}

    /**
     * One actor of a commit.
     *
     * @param user the account, or null
     * @param answered false when the response could not be read: a null {@code user} then says nothing
     */
    record CommitActor(String email, @Nullable GitHubUserDTO user, boolean answered) {}
}
