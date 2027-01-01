package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.commit;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CommitIdentityProvider;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CommitIdentityStop;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CredentialGeneration;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.ProviderCredentialPauseRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.actors.GitLabUserService;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Component;

/** Reads GitLab's own author account for an email on a representative commit. */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
public class GitLabCommitIdentityProvider implements CommitIdentityProvider {

    private final GitLabGraphQlClientProvider clients;
    private final GitLabSyncProperties properties;
    private final GitLabUserService users;
    private final Removals removals;
    private final ActiveConnections connections;
    private final ConnectionStatus connectionStatus;
    private final ProviderCredentialPauseRepository pauses;

    @JsonIgnoreProperties(ignoreUnknown = true)
    record Actor(
            String id,
            String username,
            @Nullable String name,
            @Nullable String avatarUrl,
            @Nullable String webUrl,
            @Nullable String publicEmail,
            @Nullable Boolean bot) {}

    record CommitNode(
            String sha,
            @Nullable String authorEmail,
            @Nullable Actor author) {}

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public Batch answer(
            String nameWithOwner, long serverId, long scopeId, ActiveConnection asked, Set<Question> questions) {
        Map<Question, Answer> answers = new HashMap<>();
        CommitIdentityStop outage = null;
        HttpGraphQlClient client;
        try {
            client = clients.forConnection(scopeId, asked.fencingToken(), properties.graphqlTimeout());
        } catch (ConnectionEndedException
                | IllegalStateException
                | CredentialUnreadableException
                | MissingCredentialKeyException unusable) {
            return new Batch(answers, CommitIdentityStop.credentialLost());
        }
        for (var question : questions) {
            var current = current(scopeId, asked);
            if (current.isEmpty()) {
                return new Batch(answers, CommitIdentityStop.credentialLost());
            }
            var generation = CredentialGeneration.of(current.get().fencingToken());
            var paused = pauses.pausedUntil(scopeId, generation.connectionId(), generation.generation());
            if (paused.isPresent()) {
                return new Batch(answers, CommitIdentityStop.alreadyStored(paused.get(), generation));
            }
            ClientGraphQlResponse response = null;
            CommitIdentityStop stop;
            try {
                response = client.documentName("GetCommitIdentity")
                        .variable("fullPath", nameWithOwner)
                        .variable("sha", question.sha())
                        .execute()
                        .block();
                stop = CommitIdentityStop.after(replyOf(response), generation);
            } catch (RuntimeException failure) {
                stop = CommitIdentityStop.after(failure, generation);
                logFailure(serverId, failure);
            }
            if (stop != null && stop.isOutage()) {
                // One failing SHA must not prevent the next question. Stop after a second outage.
                if (outage != null) return new Batch(answers, outage);
                outage = stop;
            } else if (stop != null) {
                return new Batch(answers, stop);
            } else if (response != null) {
                try {
                    var answer = answer(serverId, question, response);
                    if (answer != null) answers.put(question, answer);
                } catch (RuntimeException failure) {
                    logFailure(serverId, failure);
                }
            }
        }
        return new Batch(answers, outage);
    }

    private static ProviderReply replyOf(@Nullable ClientGraphQlResponse response) {
        return response == null
                ? new ProviderReply.Failed(ProviderReply.FailureKind.SERVER, "no response")
                : ProviderReply.classify(ProviderReply.graphQlSignal(response, null, error -> false), Instant.now());
    }

    private static void logFailure(long serverId, RuntimeException failure) {
        log.warn(
                "GitLab commit identity read failed: serverId={}, cause={}",
                serverId,
                failure.getClass().getSimpleName());
    }

    /** Null when GitLab's answer does not settle the email. */
    private @Nullable Answer answer(long serverId, Question question, ClientGraphQlResponse response) {
        if (!response.isValid() || !response.getErrors().isEmpty()) return null;
        var field = response.field("project.repository.commit");
        if (!(field.getValue() instanceof Map<?, ?> raw)
                || !raw.containsKey("author")
                || !raw.containsKey("authorEmail")) {
            return null;
        }
        var commit = field.toEntity(CommitNode.class);
        if (commit == null
                || !question.sha().equals(commit.sha())
                || !question.email().equalsIgnoreCase(commit.authorEmail())) {
            return null;
        }
        var actor = commit.author();
        if (actor == null) return new Answer.NoAccount();
        long nativeId = GitLabSyncConstants.extractNumericId(actor.id());
        if (removals.isRemoved(serverId, Long.toString(nativeId), null)) return new Answer.Erased();
        var local = users.findOrCreateUser(
                new GitLabUserLookup(
                        actor.id(),
                        actor.username(),
                        actor.name(),
                        actor.avatarUrl(),
                        actor.webUrl(),
                        actor.publicEmail(),
                        actor.bot()),
                serverId);
        return local == null || local.getId() == null ? null : new Answer.Account(local.getId(), nativeId);
    }

    /** The scope's connection to this server, if it still has one with a token that reads. */
    private Optional<ActiveConnection> current(long scopeId, ActiveConnection asked) {
        try {
            return connections
                    .findForRequests(scopeId, asked.connectionId())
                    .filter(source -> IntegrationKind.GITLAB.equals(source.kind())
                            && asked.fencingToken().equals(source.fencingToken())
                            && connectionStatus.hasToken(scopeId, asked.connectionId()));
        } catch (CredentialUnreadableException | MissingCredentialKeyException ignored) {
            // The connection records the unreadable credential. The answers so far stay.
            return Optional.empty();
        }
    }
}
