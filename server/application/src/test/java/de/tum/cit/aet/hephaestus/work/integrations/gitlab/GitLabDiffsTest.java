package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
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
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests.Diff;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests.Diffs;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests.Refs;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests.Revision;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabWorkRequests.Subject;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.ChangePage;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class GitLabDiffsTest extends BaseUnitTest {
    private static final String HEAD = "a".repeat(40);
    private static final Address ROOT =
            new Address(ItemKind.GITLAB_MERGE_REQUEST, "54", "change", Optional.empty(), Optional.of(HEAD));
    private static final GitLabDiffs.Merge MERGE = new GitLabDiffs.Merge(
            new Requests.Receiver(1, 2), new Subject(55, 7, true), 56, HEAD, Set.of(new PersonIdentity(3, "42", null)));
    private final ConnectionClients clients = mock(ConnectionClients.class);
    private final GitLabDiffs changes = new GitLabDiffs(clients);

    private static Revision revision(String sha, int count) {
        return new Revision(
                56,
                55,
                7,
                "opened",
                sha,
                false,
                false,
                false,
                Instant.EPOCH,
                Integer.toString(count),
                new Refs("base", "start", sha));
    }

    private static Diff file(int index) {
        return new Diff("file-" + index, "file-" + index, "@@ -1 +1 @@\n-old\n+new", false, false);
    }

    private Requests.ConnectionClient client() {
        var client = mock(Requests.ConnectionClient.class);
        when(clients.open(MERGE.receiver())).thenReturn(client);
        return client;
    }

    @Test
    void pinsTheSecondPageAndDiscardsThePageWhenCaptureEnds() {
        var client = client();
        when(client.send(GitLabWorkRequests.REVISION, MERGE.subject())).thenReturn(revision(HEAD, 101));
        when(client.send(GitLabWorkRequests.DIFFS, new Diffs(MERGE.subject(), 1)))
                .thenReturn(
                        IntStream.range(0, 100).mapToObj(GitLabDiffsTest::file).toList());
        when(client.send(GitLabWorkRequests.DIFFS, new Diffs(MERGE.subject(), 2)))
                .thenReturn(List.of(file(100)));
        ChangePage.capture(() -> {
            var first = changes.search(MERGE, new Search(ROOT, "", new Page(0, 100)));
            assertThat(first.items()).hasSize(100);
            assertThat(first.completeAt()).isEmpty();
            var rest = changes.search(MERGE, new Search(ROOT, "", first.next().orElseThrow()));
            assertThat(rest.items()).singleElement().satisfies(address -> {
                assertThat(address.member()).contains("file-100");
                var opened = (Content) changes.open(MERGE, address);
                assertThat(opened.value().version()).isEqualTo(HEAD);
                assertThat(opened.writers()).isEqualTo(MERGE.writers());
                assertThat(opened.gap()).isEmpty();
            });
            assertThat(rest.next()).isEmpty();
            assertThat(rest.completeAt()).contains(HEAD);
            assertThat(rest.gap()).isEmpty();
            return rest;
        });
        verify(client).send(GitLabWorkRequests.DIFFS, new Diffs(MERGE.subject(), 1));
        verify(client).send(GitLabWorkRequests.DIFFS, new Diffs(MERGE.subject(), 2));
        when(client.send(GitLabWorkRequests.REVISION, MERGE.subject())).thenReturn(revision("new", 101));
        assertThat(changes.search(MERGE, new Search(ROOT, "", new Page(100, 100)))
                        .gap())
                .contains(Gap.UNAVAILABLE);
    }

    @Test
    void aPushDuringTheReadCannotLabelLaterDiffsWithTheEarlierHead() {
        var client = client();
        when(client.send(GitLabWorkRequests.REVISION, MERGE.subject()))
                .thenReturn(revision(HEAD, 1), revision("new", 1));
        when(client.send(GitLabWorkRequests.DIFFS, new Diffs(MERGE.subject(), 1)))
                .thenReturn(List.of(file(1)));
        var answer = changes.search(MERGE, new Search(ROOT, "", new Page(0, 100)));
        assertThat(answer.items()).isEmpty();
        assertThat(answer.gap()).contains(Gap.INCOMPLETE);
    }

    @Test
    void refusesToProveAbsenceFromAnOmittedOrTruncatedPatch() {
        var client = client();
        when(client.send(GitLabWorkRequests.REVISION, MERGE.subject())).thenReturn(revision(HEAD, 2));
        when(client.send(GitLabWorkRequests.DIFFS, new Diffs(MERGE.subject(), 1)))
                .thenReturn(List.of(
                        new Diff("binary", "binary", null, true, false),
                        new Diff("long", "long", "+one", false, true)));
        var page = new Page(0, 100);
        var answer = changes.search(MERGE, new Search(ROOT, "missing", page));
        assertThat(answer.gap()).contains(Gap.INCOMPLETE);
        var names = changes.search(MERGE, new Search(ROOT, "", page));
        assertThat(names.completeAt()).contains(HEAD);
        assertThat(names.items())
                .hasSize(2)
                .allSatisfy(address -> assertThat(((Content) changes.open(MERGE, address)).gap())
                        .contains(Gap.INCOMPLETE));
    }

    @Test
    void retriesAShortPageOnceBeforeUsingItForSearchAndOpen() {
        var client = client();
        when(client.send(GitLabWorkRequests.REVISION, MERGE.subject())).thenReturn(revision(HEAD, 1));
        var page = new Diffs(MERGE.subject(), 1);
        when(client.send(GitLabWorkRequests.DIFFS, page)).thenReturn(List.of()).thenReturn(List.of(file(1)));
        ChangePage.capture(() -> {
            var result = changes.search(MERGE, new Search(ROOT, "", new Page(0, 100)));
            assertThat(result.completeAt()).contains(HEAD);
            assertThat(changes.open(MERGE, result.items().getFirst())).isInstanceOf(Content.class);
            return result;
        });
        verify(client, times(2)).send(GitLabWorkRequests.DIFFS, page);
    }

    @Test
    void aShortPageIsNotEvidenceThatThereAreNoDiffs() {
        var client = client();
        when(client.send(GitLabWorkRequests.REVISION, MERGE.subject())).thenReturn(revision(HEAD, 1));
        when(client.send(GitLabWorkRequests.DIFFS, new Diffs(MERGE.subject(), 1)))
                .thenReturn(List.of());
        assertThat(changes.search(MERGE, new Search(ROOT, "", new Page(0, 100))).gap())
                .contains(Gap.INCOMPLETE);
        verify(client, times(2)).send(GitLabWorkRequests.DIFFS, new Diffs(MERGE.subject(), 1));
    }
}
