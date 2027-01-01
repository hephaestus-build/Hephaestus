package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CommitIdentityProvider.Answer;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CommitIdentityProvider.Question;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CommitIdentityStop.Pause;
import de.tum.cit.aet.hephaestus.context.integrations.git.commit.identity.CredentialGeneration;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.commit.GitHubCommitActorReader.CommitActor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class GitHubCommitIdentityProviderTest extends BaseUnitTest {

    private static final String SHA = "a".repeat(40);
    private static final Question QUESTION = new Question(SHA, "someone@example.com");

    @Mock
    private GitHubCommitActorReader commits;

    private final ActiveConnection connection = gitHubApp(1L, 1L);

    @Mock
    private GitHubUserProcessor users;

    @Mock
    private Removals removals;

    private GitHubCommitIdentityProvider provider;

    @BeforeEach
    void setUp() {
        provider = new GitHubCommitIdentityProvider(commits, users, removals);
    }

    private static GitHubUserDTO account(long databaseId) {
        return new GitHubUserDTO(
                null, databaseId, "login" + databaseId, null, null, null, null, ProviderUser.Type.USER);
    }

    private Map<Question, Answer> ask(List<CommitActor> actors) {
        when(commits.fetchCommitActors("o/r", 9L, connection.fencingToken(), List.of(SHA)))
                .thenReturn(new GitHubCommitActorReader.CommitActors(Map.of(SHA, actors), null));
        return provider.answer("o/r", 7L, 9L, connection, Set.of(QUESTION)).answers();
    }

    @Test
    void shouldNameTheAccountOfTheActorWithTheEmail() {
        var local = new ProviderUser();
        local.setId(3L);
        when(users.ensureExists(any(), any())).thenReturn(local);

        var answers = ask(List.of(
                new CommitActor("other@example.com", account(1L), true),
                new CommitActor("SOMEONE@example.com", account(2L), true)));

        assertThat(answers).containsEntry(QUESTION, new Answer.Account(3L, 2L));
    }

    @Test
    void shouldSayNoAccountWhenTheActorWithTheEmailHasNoUser() {
        var answers = ask(List.of(new CommitActor("someone@example.com", null, true)));

        assertThat(answers).containsEntry(QUESTION, new Answer.NoAccount());
    }

    @Test
    void shouldGiveNoAnswerWhenTheActorCouldNotBeRead() {
        var answers = ask(List.of(new CommitActor("someone@example.com", null, false)));

        assertThat(answers).isEmpty();
    }

    @Test
    void shouldGiveNoAnswerWhenNoActorHasTheEmail() {
        var answers = ask(List.of(new CommitActor("other@example.com", account(1L), true)));

        assertThat(answers).isEmpty();
    }

    @Test
    void shouldGiveNoAnswerWhenActorsWithTheEmailDisagree() {
        var answers = ask(List.of(
                new CommitActor("someone@example.com", account(1L), true),
                new CommitActor("someone@example.com", null, true)));

        assertThat(answers).isEmpty();
    }

    @Test
    void shouldNotCreateAUserForAnErasedAccount() {
        when(removals.isRemoved(7L, "2", null)).thenReturn(true);

        var answers = ask(List.of(new CommitActor("someone@example.com", account(2L), true)));

        assertThat(answers).containsEntry(QUESTION, new Answer.Erased());
        verify(users, never()).ensureExists(any(), any());
    }

    @Test
    void shouldRecognizeAnErasedPersonByTheirPrivateAddressWithoutAskingGitHub() {
        var question = new Question(SHA, "5+gone@users.noreply.github.com");
        when(removals.isRemoved(7L, "5", null)).thenReturn(true);

        assertThat(provider.answer("o/r", 7L, 9L, connection, Set.of(question)).answers())
                .containsExactlyEntriesOf(Map.of(question, new Answer.Erased()));

        verifyNoInteractions(commits);
    }

    @Test
    void shouldGiveNoAnswerWhenGitHubDoesNotReturnTheCommit() {
        when(commits.fetchCommitActors("o/r", 9L, connection.fencingToken(), List.of(SHA)))
                .thenReturn(new GitHubCommitActorReader.CommitActors(Map.of(), null));

        assertThat(provider.answer("o/r", 7L, 9L, connection, Set.of(QUESTION)).answers())
                .isEmpty();
    }

    @Test
    void shouldDeferEveryUnansweredCommitOfAThrottledReadThoughTheQuotaLooksFree() {
        // A secondary limit, or a throttle answered with HTTP 200, while the tracked primary quota still has room.
        var pause = new Pause(Instant.now().plus(Duration.ofMinutes(3)), new CredentialGeneration(1L, 0L));
        when(commits.fetchCommitActors("o/r", 9L, connection.fencingToken(), List.of(SHA)))
                .thenReturn(new GitHubCommitActorReader.CommitActors(Map.of(), pause));

        var batch = provider.answer("o/r", 1L, 9L, connection, Set.of(QUESTION));
        assertThat(batch.answers()).isEmpty();
        assertThat(batch.stop()).isEqualTo(pause);
    }

    @Test
    void shouldDeferAnEmailThatAThrottledCommitLeftWithoutAnAnswerAndAnswerTheNamedOne() {
        var local = new ProviderUser();
        local.setId(3L);
        when(users.ensureExists(any(), any())).thenReturn(local);
        Question committer = new Question(SHA, "committer@example.com");
        var pause = new Pause(Instant.now().plus(Duration.ofMinutes(3)), new CredentialGeneration(1L, 0L));
        // Under the throttle, the committer's null user is no answer, and the author's account is one.
        when(commits.fetchCommitActors("o/r", 9L, connection.fencingToken(), List.of(SHA)))
                .thenReturn(new GitHubCommitActorReader.CommitActors(
                        Map.of(
                                SHA,
                                List.of(
                                        new CommitActor("someone@example.com", account(2L), true),
                                        new CommitActor("committer@example.com", null, false))),
                        pause));

        var mixed = provider.answer("o/r", 7L, 9L, connection, new LinkedHashSet<>(List.of(QUESTION, committer)));
        var answered = provider.answer("o/r", 7L, 9L, connection, Set.of(QUESTION));
        assertThat(mixed.answers()).containsExactlyEntriesOf(Map.of(QUESTION, new Answer.Account(3L, 2L)));
        assertThat(answered.answers()).isEqualTo(mixed.answers());
        assertThat(mixed.stop()).isEqualTo(pause);
        assertThat(answered.stop()).isEqualTo(mixed.stop());
    }
}
