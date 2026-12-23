package de.tum.cit.aet.hephaestus.work.scm.github.commit;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonProcessingSuppression;
import de.tum.cit.aet.hephaestus.connections.connection.SourceConnection;
import de.tum.cit.aet.hephaestus.work.scm.domain.commit.identity.CommitIdentityProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.commit.CommitAuthorEnrichmentService.CommitActor;
import de.tum.cit.aet.hephaestus.work.scm.github.user.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.user.dto.GitHubUserDTO;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Reads GitHub's answer from {@code GitActor.user}: GitHub states that it is the account of the actor's email. One
 * representative commit therefore answers for that email on the repository.
 */
@Component
@RequiredArgsConstructor
public class GitHubCommitIdentityProvider implements CommitIdentityProvider {

    private final CommitAuthorEnrichmentService commits;
    private final GitHubUserProcessor users;
    private final PersonProcessingSuppression suppression;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public Batch answer(
            String nameWithOwner, long providerId, long scopeId, SourceConnection connection, Set<Question> questions) {
        var shas = questions.stream().map(Question::sha).distinct().toList();
        var actors = commits.fetchCommitActors(nameWithOwner, scopeId, connection.fencingToken(), shas);
        Instant until = actors.pausedUntil();
        Map<Question, Answer> answers = new HashMap<>();
        for (var question : questions) {
            var commitActors = actors.bySha().get(question.sha());
            var answer = commitActors == null ? null : answer(providerId, question.email(), commitActors);
            if (answer != null) answers.put(question, answer);
        }
        if (until == null) return new Batch(answers, null);
        var generation = CredentialGeneration.of(connection.fencingToken());
        return new Batch(
                answers, actors.outage() ? Pause.afterOutage(until, generation) : new Pause(until, generation));
    }

    /** Actors with the same email must agree. If they do not, GitHub gave no single answer. */
    private @Nullable Answer answer(long providerId, String email, List<CommitActor> actors) {
        var matching = actors.stream()
                .filter(actor -> email.equalsIgnoreCase(actor.email()))
                .toList();
        if (matching.isEmpty() || !matching.stream().allMatch(CommitActor::answered)) {
            return null;
        }
        var accounts = matching.stream()
                .map(CommitActor::user)
                .map(user -> user == null ? null : user.getDatabaseId())
                .distinct()
                .toList();
        if (accounts.size() != 1) {
            return null;
        }
        GitHubUserDTO user = matching.getFirst().user();
        if (user == null) {
            return new Answer.NoAccount();
        }
        long nativeId = Objects.requireNonNull(user.getDatabaseId());
        if (suppression.isSuppressed(providerId, Long.toString(nativeId), null)) {
            return new Answer.Erased();
        }
        var local = users.ensureExists(user, providerId);
        return local == null ? null : new Answer.Account(Objects.requireNonNull(local.getId()), nativeId);
    }
}
