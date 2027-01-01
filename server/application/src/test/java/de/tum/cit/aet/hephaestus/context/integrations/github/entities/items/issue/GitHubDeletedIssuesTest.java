package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.DeletedIssuesFixture.NAME;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.DeletedIssuesFixture.NATIVE_ID;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.DeletedIssuesFixture.NUMBER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWritesFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.client.GitHubCallsFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.DeletedIssuesFixture.Answer;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.PassThroughTransactionTemplate;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class GitHubDeletedIssuesTest extends BaseUnitTest {
    private static final String REPOSITORY = "/repos/" + NAME;
    private static final String ISSUE = REPOSITORY + "/issues/" + NUMBER;
    private static final Answer SHOWN = Answer.of(200, "{\"id\":" + NATIVE_ID + ",\"has_issues\":true}");
    private static final Answer REFUSED = Answer.of(404);
    private static final Answer DELETED = Answer.of(410);

    private final DeletedIssuesFixture fixture = new DeletedIssuesFixture();

    @Test
    void shouldEraseAnIssueThatGitHubCallsDeleted() {
        fixture.answer(REPOSITORY, SHOWN);
        fixture.answer(ISSUE, DELETED);

        var found = erase(false);

        assertThat(found.numbers()).containsExactly(NUMBER);
        assertThat(found.complete()).isTrue();
        fixture.verifyErased(true);
    }

    private record NoProof(String name, Answer issue, boolean complete, List<Answer> repository) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<NoProof> noProofs() {
        return Stream.of(
                new NoProof("issue is there", Answer.of(200), true, List.of(SHOWN)),
                new NoProof("issue is hidden", REFUSED, true, List.of(SHOWN)),
                new NoProof("issue has moved", Answer.of(301), true, List.of(SHOWN)),
                new NoProof(
                        "issues are off",
                        DELETED,
                        true,
                        List.of(Answer.of(200, "{\"id\":" + NATIVE_ID + ",\"has_issues\":false}"))),
                new NoProof("access is lost", REFUSED, true, List.of(REFUSED)),
                new NoProof("access is lost during the reads", DELETED, true, List.of(SHOWN, REFUSED)),
                new NoProof(
                        "repository has moved",
                        DELETED,
                        true,
                        List.of(Answer.of(301, "{\"message\":\"Moved Permanently\"}"))),
                new NoProof(
                        "another repository has the name",
                        DELETED,
                        true,
                        List.of(Answer.of(200, "{\"id\":1,\"has_issues\":true}"))),
                new NoProof("limit", Answer.limited(), false, List.of(SHOWN)),
                new NoProof("limit after the issue", DELETED, false, List.of(SHOWN, Answer.limited())),
                new NoProof("token is refused", Answer.of(401), false, List.of(SHOWN)),
                new NoProof("outage", Answer.of(503), false, List.of(SHOWN)),
                new NoProof("outage after the issue", DELETED, false, List.of(SHOWN, Answer.of(503))));
    }

    @ParameterizedTest
    @MethodSource("noProofs")
    void shouldEraseNothingWhenGitHubDoesNotSayThatTheIssueWasDeleted(NoProof answers) {
        fixture.answer(REPOSITORY, answers.repository.toArray(Answer[]::new));
        fixture.answer(ISSUE, answers.issue);

        var found = erase(false);

        assertThat(found.numbers()).isEmpty();
        assertThat(found.complete()).isEqualTo(answers.complete);
        fixture.verifyErased(false);
    }

    @Test
    void shouldEraseNothingAfterACancel() {
        fixture.answer(REPOSITORY, SHOWN);
        fixture.answer(ISSUE, DELETED);

        assertThat(erase(true).numbers()).isEmpty();
        fixture.verifyErased(false);
    }

    private ProvenDeletions erase(boolean cancelled) {
        var properties = mock(GitHubSyncProperties.class);
        when(properties.graphqlTimeout()).thenReturn(Duration.ofSeconds(5));
        var github = GitHubCallsFixture.over(
                (request, _) -> fixture.answerTo(request.url().getPath()), "token");
        var connection = ActiveConnectionFixtures.token(IntegrationKind.GITHUB, 10L, "https://github.com");
        return new GitHubDeletedIssues(
                        github,
                        properties,
                        fixture.deletedIssues(),
                        SourceWritesFixture.over(new PassThroughTransactionTemplate()))
                .erase(
                        new SourceGrant(1L, connection.fencingToken()),
                        fixture.repository(),
                        Set.of(1),
                        () -> cancelled);
    }
}
