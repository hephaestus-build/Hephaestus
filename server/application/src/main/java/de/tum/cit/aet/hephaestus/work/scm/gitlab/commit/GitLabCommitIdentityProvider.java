package de.tum.cit.aet.hephaestus.work.scm.gitlab.commit;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityProvider;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.ProviderCredentialPauseRepository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.GitLabSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabSyncConstants;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.common.GitLabUserLookup;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.user.GitLabUserService;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.stereotype.Component;

/** Reads GitLab's own author account for an email on a representative commit. */
@Component
@RequiredArgsConstructor
@Slf4j
@ConditionalOnProperty(name = "hephaestus.integration.gitlab.enabled", havingValue = "true")
public class GitLabCommitIdentityProvider implements CommitIdentityProvider {

    private final GitLabCalls gitlab;
    private final GitLabGraphQlClientProvider clients;
    private final GitLabSyncProperties properties;
    private final GitLabUserService users;
    private final PersonProcessingSuppression suppression;
    private final SourceCredentials connections;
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
            String nameWithOwner,
            long providerId,
            long scopeId,
            SourceAccess initialCredential,
            Set<Question> questions) {
        Map<Question, Answer> answers = new HashMap<>();
        String serverUrl = initialCredential.source().serverUrl();
        Pause outage = null;
        HttpGraphQlClient client;
        try {
            // Before the connection is compared below, so that a later connection answers nothing.
            client = clients.forReads(gitlab.ofWorkspace(scopeId), properties.graphqlTimeout());
        } catch (IllegalStateException | CredentialUnreadableException | MissingCredentialKeyException unusable) {
            return new Batch(answers, new CredentialLost());
        }
        for (var question : questions) {
            var current = current(scopeId, serverUrl);
            if (current.isEmpty()) {
                return new Batch(answers, new CredentialLost());
            }
            var credential = current.get();
            var generation = CredentialGeneration.of(credential.source().fencingToken());
            var paused = pauses.pausedUntil(scopeId, generation.connectionId(), generation.generation());
            if (paused.isPresent()) {
                return new Batch(answers, Pause.alreadyStored(paused.get(), generation));
            }
            boolean answered = false;
            try {
                var response = client.documentName("GetCommitIdentity")
                        .variable("fullPath", nameWithOwner)
                        .variable("sha", question.sha())
                        .execute()
                        .block();
                answered = true;
                if (response == null
                        || !response.isValid()
                        || !response.getErrors().isEmpty()) {
                    continue;
                }
                var field = response.field("project.repository.commit");
                if (!(field.getValue() instanceof Map<?, ?> raw)
                        || !raw.containsKey("author")
                        || !raw.containsKey("authorEmail")) {
                    continue;
                }
                var commit = field.toEntity(CommitNode.class);
                if (commit == null
                        || !question.sha().equals(commit.sha())
                        || !question.email().equalsIgnoreCase(commit.authorEmail())) {
                    continue;
                }
                var actor = commit.author();
                if (actor == null) {
                    answers.put(question, new Answer.NoAccount());
                    continue;
                }
                long nativeId = GitLabSyncConstants.extractNumericId(actor.id());
                if (suppression.isSuppressed(providerId, Long.toString(nativeId), null)) {
                    answers.put(question, new Answer.Erased());
                    continue;
                }
                var local = users.findOrCreateUser(
                        new GitLabUserLookup(
                                actor.id(),
                                actor.username(),
                                actor.name(),
                                actor.avatarUrl(),
                                actor.webUrl(),
                                actor.publicEmail(),
                                actor.bot()),
                        providerId);
                if (local != null && local.getId() != null) {
                    answers.put(question, new Answer.Account(local.getId(), nativeId));
                }
            } catch (RuntimeException exception) {
                var limited = ProviderReply.causeOf(exception, ProviderReply.ThrottleException.class);
                if (limited != null) {
                    return new Batch(answers, new Pause(limited.until(), generation));
                }
                if (ProviderReply.causeOf(exception, ConnectionEndedException.class) != null) {
                    return new Batch(answers, new CredentialLost());
                }
                var refusal = ProviderReply.refusalOf(exception);
                if (refusal != null
                        && ProviderReply.classify(ProviderReply.signalOf(refusal), Instant.now())
                                instanceof ProviderReply.AuthLost
                        && !connections.isCurrent(scopeId, credential.source().fencingToken())) {
                    return new Batch(answers, new CredentialLost());
                }
                if (!answered && TransientFailures.isTransient(exception)) {
                    // One failing SHA must not prevent the next question. Stop after a second transport failure.
                    if (outage != null) return new Batch(answers, outage);
                    outage = Pause.afterOutage(Instant.now().plus(ProviderReply.UNNAMED_WAIT), generation);
                }
                log.warn(
                        "GitLab commit identity read failed: providerId={}, cause={}",
                        providerId,
                        exception.getClass().getSimpleName());
            }
        }
        return new Batch(answers, outage);
    }

    /** The scope's credential for this server, if it still has one that reads. */
    private Optional<SourceAccess> current(long scopeId, String serverUrl) {
        try {
            return connections
                    .withToken(scopeId)
                    .filter(credential -> credential.source().kind() == IntegrationKind.GITLAB
                            && serverUrl.equals(credential.source().serverUrl()));
        } catch (CredentialUnreadableException | MissingCredentialKeyException ignored) {
            // The connection records the unreadable credential. The answers so far stay.
            return Optional.empty();
        }
    }
}
