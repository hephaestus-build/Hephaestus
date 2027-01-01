package de.tum.cit.aet.hephaestus.work.integrations.github;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubRequests.Conversation;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests.File;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests.Files;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests.Ref;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubWorkRequests.Revision;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.ChangePage;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClientResponseException;

class GitHubChangesTest extends BaseUnitTest {
    private static final String HEAD = "a".repeat(40);
    private static final Address ROOT =
            new Address(ItemKind.GITHUB_PULL_REQUEST, "54", "change", Optional.empty(), Optional.of(HEAD));
    private static final GitHubChanges.Pull PULL = new GitHubChanges.Pull(
            new Requests.Receiver(1, 2),
            new Conversation("example/project", 7, true, Optional.empty()),
            "node",
            HEAD,
            Set.of(new PersonIdentity(3, "42", null)));
    private final ConnectionClients clients = mock(ConnectionClients.class);
    private final GitHubChanges changes = new GitHubChanges(clients);

    private static Revision revision(String sha, int count) {
        return new Revision("node", "open", Instant.EPOCH, new Ref(sha), new Ref("base"), count, false, false, false);
    }

    private static File file(int index) {
        return new File("file-" + index, "modified", "@@ -1 +1 @@\n-old\n+new", 1, 1);
    }

    private Requests.ConnectionClient client() {
        var client = mock(Requests.ConnectionClient.class);
        when(clients.open(PULL.receiver())).thenReturn(client);
        return client;
    }

    @Test
    void pinsTheSecondPageAndDiscardsThePageWhenCaptureEnds() {
        var client = client();
        when(client.send(GitHubWorkRequests.REVISION, PULL.conversation())).thenReturn(revision(HEAD, 101));
        when(client.send(GitHubWorkRequests.FILES, new Files(PULL.conversation(), 1)))
                .thenReturn(IntStream.range(0, 100)
                        .mapToObj(GitHubChangesTest::file)
                        .toList());
        when(client.send(GitHubWorkRequests.FILES, new Files(PULL.conversation(), 2)))
                .thenReturn(List.of(file(100)));
        ChangePage.capture(() -> {
            var first = changes.search(PULL, new Search(ROOT, "", new Page(0, 100)));
            assertThat(first.items()).hasSize(100);
            assertThat(first.completeAt()).isEmpty();
            var rest = changes.search(PULL, new Search(ROOT, "", first.next().orElseThrow()));
            assertThat(rest.items()).singleElement().satisfies(address -> {
                assertThat(address.member()).contains("file-100");
                var opened = (Content) changes.open(PULL, address);
                assertThat(opened.value().version()).isEqualTo(HEAD);
                assertThat(opened.writers()).isEqualTo(PULL.writers());
                assertThat(opened.gap()).isEmpty();
            });
            assertThat(rest.next()).isEmpty();
            assertThat(rest.completeAt()).contains(HEAD);
            assertThat(rest.gap()).isEmpty();
            return rest;
        });
        verify(client).send(GitHubWorkRequests.FILES, new Files(PULL.conversation(), 1));
        verify(client).send(GitHubWorkRequests.FILES, new Files(PULL.conversation(), 2));
        when(client.send(GitHubWorkRequests.REVISION, PULL.conversation())).thenReturn(revision("new", 101));
        assertThat(changes.search(PULL, new Search(ROOT, "", new Page(100, 100)))
                        .gap())
                .contains(Gap.UNAVAILABLE);
    }

    @Test
    void aPushDuringTheReadCannotLabelLaterFilesWithTheEarlierHead() {
        var client = client();
        when(client.send(GitHubWorkRequests.REVISION, PULL.conversation()))
                .thenReturn(revision(HEAD, 1), revision("new", 1));
        when(client.send(GitHubWorkRequests.FILES, new Files(PULL.conversation(), 1)))
                .thenReturn(List.of(file(1)));
        var answer = changes.search(PULL, new Search(ROOT, "", new Page(0, 100)));
        assertThat(answer.items()).isEmpty();
        assertThat(answer.gap()).contains(Gap.INCOMPLETE);
    }

    @Test
    void refusesToProveAbsenceFromAnOmittedOrTruncatedPatch() {
        var client = client();
        when(client.send(GitHubWorkRequests.REVISION, PULL.conversation())).thenReturn(revision(HEAD, 2));
        when(client.send(GitHubWorkRequests.FILES, new Files(PULL.conversation(), 1)))
                .thenReturn(List.of(new File("binary", "added", null, 0, 0), new File("long", "added", "+one", 2, 0)));
        var page = new Page(0, 100);
        var answer = changes.search(PULL, new Search(ROOT, "missing", page));
        assertThat(answer.gap()).contains(Gap.INCOMPLETE);
        var names = changes.search(PULL, new Search(ROOT, "", page));
        assertThat(names.completeAt()).contains(HEAD);
        assertThat(names.items())
                .hasSize(2)
                .allSatisfy(address -> assertThat(((Content) changes.open(PULL, address)).gap())
                        .contains(Gap.INCOMPLETE));
    }

    @Test
    void distinguishesAnAccessRefusalFromAThrottleWithTheSameStatus() {
        var client = client();
        var headers = new HttpHeaders();
        headers.set(HttpHeaders.RETRY_AFTER, "30");
        when(client.send(GitHubWorkRequests.REVISION, PULL.conversation()))
                .thenThrow(new IllegalStateException(WebClientResponseException.create(
                        403, "Forbidden", HttpHeaders.EMPTY, new byte[0], null)))
                .thenThrow(WebClientResponseException.create(403, "Forbidden", headers, new byte[0], null));
        var search = new Search(ROOT, "", new Page(0, 100));
        assertThat(changes.search(PULL, search).gap()).contains(Gap.REFUSED);
        assertThat(changes.search(PULL, search).gap()).contains(Gap.UNAVAILABLE);
    }

    @Test
    void aShortPageIsNotEvidenceThatThereAreNoFiles() {
        var client = client();
        when(client.send(GitHubWorkRequests.REVISION, PULL.conversation())).thenReturn(revision(HEAD, 1));
        when(client.send(GitHubWorkRequests.FILES, new Files(PULL.conversation(), 1)))
                .thenReturn(List.of());
        assertThat(changes.search(PULL, new Search(ROOT, "", new Page(0, 100))).gap())
                .contains(Gap.INCOMPLETE);
    }
}
