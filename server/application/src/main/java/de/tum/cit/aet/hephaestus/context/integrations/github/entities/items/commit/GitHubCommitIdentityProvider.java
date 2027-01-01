package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.CommitAuthorResolver;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CommitIdentityProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit.GitHubCommitActorReader.CommitActor;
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

    private final GitHubCommitActorReader commits;
    private final GitHubUserProcessor users;
    private final Removals removals;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    /** No sync of GitHub asks about a person of a commit, so the correction asks about each of them. */
    @Override
    public boolean asksAboutEveryActor() {
        return true;
    }

    @Override
    public Batch answer(
            String nameWithOwner, long serverId, long scopeId, ActiveConnection connection, Set<Question> questions) {
        Map<Question, Answer> answers = new HashMap<>();
        // GitHub writes the account id into its private addresses, so an erased person needs no answer of GitHub.
        for (var question : questions)
            if (namesErasedAccount(serverId, question.email())) answers.put(question, new Answer.Erased());
        var open = questions.stream()
                .filter(question -> !answers.containsKey(question))
                .toList();
        if (open.isEmpty()) return new Batch(answers, null);
        var shas = open.stream().map(Question::sha).distinct().toList();
        var actors = commits.fetchCommitActors(nameWithOwner, scopeId, connection.fencingToken(), shas);
        for (var question : open) {
            var commitActors = actors.bySha().get(question.sha());
            var answer = commitActors == null ? null : answer(serverId, question.email(), commitActors);
            if (answer != null) answers.put(question, answer);
        }
        return new Batch(answers, actors.stop());
    }

    private boolean namesErasedAccount(long serverId, String email) {
        Long account = CommitAuthorResolver.extractNativeIdFromNoreply(email);
        return account != null && removals.isRemoved(serverId, Long.toString(account), null);
    }

    /** Actors with the same email must agree. If they do not, GitHub gave no single answer. */
    private @Nullable Answer answer(long serverId, String email, List<CommitActor> actors) {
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
        if (removals.isRemoved(serverId, Long.toString(nativeId), null)) {
            return new Answer.Erased();
        }
        var local = users.ensureExists(user, serverId);
        return local == null ? null : new Answer.Account(Objects.requireNonNull(local.getId()), nativeId);
    }
}
