package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Diff;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Diffs;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Refs;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Revision;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabWorkRequests.Subject;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class GitLabDiffsTest extends BaseUnitTest {
    private static final String HEAD = "a".repeat(40);
    private static final Subject SUBJECT = new Subject(55, 7, true);
    private final Requests.ActionClient client = mock(Requests.ActionClient.class);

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

    @Test
    void retriesAShortPageOnceBeforeUsingItForDelivery() {
        when(client.send(GitLabWorkRequests.REVISION, SUBJECT)).thenReturn(revision(HEAD, 1));
        var page = new Diffs(SUBJECT, 1);
        when(client.send(GitLabWorkRequests.DIFFS, page)).thenReturn(List.of()).thenReturn(List.of(file(1)));
        assertThat(GitLabDiffs.position(client, SUBJECT, 56, HEAD, "file-1#L1")).isPresent();
        verify(client, times(2)).send(GitLabWorkRequests.DIFFS, page);
    }

    @Test
    void refusesToPlaceANoteWhenTheHeadChangesDuringTheRead() {
        when(client.send(GitLabWorkRequests.REVISION, SUBJECT))
                .thenReturn(revision(HEAD, 1))
                .thenReturn(revision("b".repeat(40), 1));
        when(client.send(GitLabWorkRequests.DIFFS, new Diffs(SUBJECT, 1))).thenReturn(List.of(file(1)));
        assertThat(GitLabDiffs.position(client, SUBJECT, 56, HEAD, "file-1#L1")).isEmpty();
    }

    @Test
    void refusesARepeatedlyIncompletePageEvenWhenTheRequestedFileIsPresent() {
        when(client.send(GitLabWorkRequests.REVISION, SUBJECT)).thenReturn(revision(HEAD, 2));
        when(client.send(GitLabWorkRequests.DIFFS, new Diffs(SUBJECT, 1))).thenReturn(List.of(file(1)));
        assertThat(GitLabDiffs.position(client, SUBJECT, 56, HEAD, "file-1#L1")).isEmpty();
    }
}
