package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.LinkedIssues;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRevision;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest.Proof;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest.Standing;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabClosingIssueClient.IssueRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.ResponseEntity;

class GitLabClosingInventoryTest extends BaseUnitTest {
    private static final ConnectionFencingToken TOKEN = new ConnectionFencingToken(5, IntegrationKind.GITLAB, 1, 1);
    private static final String UNREAD = "Issues that GitLab links to this change and that Hephaestus has not read";
    private final GitLabCalls gitlab = mock(GitLabCalls.class);
    private final GitLabCalls.Access access = mock(GitLabCalls.Access.class);
    private final GitLabClosingInventory inventory = new GitLabClosingInventory(gitlab);
    private final List<List<IssueRef>> pages = new ArrayList<>();

    @BeforeEach
    void connect() {
        when(gitlab.ofWorkspace(1, TOKEN)).thenReturn(access);
        // The last argument is the page.
        when(access.read(
                        any(),
                        ArgumentMatchers.<ParameterizedTypeReference<List<IssueRef>>>any(),
                        any(),
                        any(Object[].class)))
                .thenAnswer(call -> {
                    int page = call.<Integer>getArgument(6);
                    var body = page <= pages.size() ? pages.get(page - 1) : List.<IssueRef>of();
                    return ResponseEntity.ok(body);
                });
        answer(new GitLabClosingInventory.Request(42, 18, "head", "A title", "Closes #7\r\n"));
    }

    @Test
    void confirmsTheStoredListOnlyWhenGitLabHasTheSameOne() {
        pages.add(List.of());
        assertThat(inventory.confirms(1, current(), linked())).isTrue();
        assertThat(inventory.confirms(1, current(), linked(7))).isFalse();

        pages.set(0, List.of(new IssueRef(70, 42, 7)));
        assertThat(inventory.confirms(1, current(), linked(7))).isTrue();
        // An issue that Hephaestus has not stored or may not show looks the same as one that it does not know.
        assertThat(inventory.confirms(1, current(), linked())).isFalse();

        pages.set(0, List.of(new IssueRef(70, 43, 7)));
        assertThat(inventory.confirms(1, current(), linked(7))).isFalse();
    }

    @Test
    void readsEachPageOfTheList() {
        pages.add(IntStream.rangeClosed(1, 100)
                .mapToObj(number -> new IssueRef(number, 42, number))
                .toList());
        pages.add(List.of(new IssueRef(101, 42, 101)));
        assertThat(inventory.confirms(
                        1, current(), linked(IntStream.rangeClosed(1, 100).toArray())))
                .isFalse();
        assertThat(inventory.confirms(
                        1, current(), linked(IntStream.rangeClosed(1, 101).toArray())))
                .isTrue();
        // A server that ignores the page gives the same issues again.
        pages.set(1, pages.getFirst());
        assertThat(inventory.confirms(
                        1, current(), linked(IntStream.rangeClosed(1, 100).toArray())))
                .isFalse();
    }

    @Test
    void confirmsNothingAboutAnotherVersionOrAfterAFailedRead() {
        pages.add(List.of());
        for (var other : List.of(
                new GitLabClosingInventory.Request(42, 18, "later", "A title", "Closes #7\n"),
                new GitLabClosingInventory.Request(42, 18, "head", "Another title", "Closes #7\n"),
                new GitLabClosingInventory.Request(42, 18, "head", "A title", "Closes #8\n"),
                new GitLabClosingInventory.Request(43, 18, "head", "A title", "Closes #7\n"))) {
            answer(other);
            assertThat(inventory.confirms(1, current(), linked())).isFalse();
        }
        when(access.read(
                        any(),
                        ArgumentMatchers.<Class<GitLabClosingInventory.Request>>any(),
                        any(),
                        any(Object[].class)))
                .thenThrow(new IllegalStateException("unavailable"));
        assertThat(inventory.confirms(1, current(), linked())).isFalse();
    }

    @Test
    void asksNothingWhenAnotherGapStays() {
        var unread = new LinkedIssues.Linked(
                List.of(), List.of(), List.of(9), List.of(), List.of(), List.of(UNREAD, "1 issue"), List.of(), true);
        assertThat(inventory.confirms(1, current(), unread)).isFalse();
        verify(gitlab, never()).ofWorkspace(1, TOKEN);
    }

    private void answer(GitLabClosingInventory.Request request) {
        when(access.read(
                        any(),
                        ArgumentMatchers.<Class<GitLabClosingInventory.Request>>any(),
                        any(),
                        any(Object[].class)))
                .thenReturn(ResponseEntity.ok(request));
    }

    private static LinkedIssues.Linked linked(int... closing) {
        var items = IntStream.of(closing)
                .mapToObj(number -> new LinkedIssues.Item(
                        number,
                        true,
                        "closesOnMerge",
                        false,
                        false,
                        "Issue",
                        StoredWork.State.OPEN,
                        null,
                        null,
                        null,
                        null))
                .toList();
        return new LinkedIssues.Linked(
                items, List.of(), List.of(), List.of(), List.of(), List.of(UNREAD), List.of(), true);
    }

    private static GitLabActivity.Snapshot current() {
        var work = mock(StoredRevision.class);
        lenient().when(work.head()).thenReturn("head");
        lenient().when(work.title()).thenReturn("A title");
        lenient().when(work.body()).thenReturn("Closes #7\n");
        return new GitLabActivity.Snapshot(
                new GitLabWorkRepository.Origin(3, 7, 8, 42, 99, 18, 55, "acme/service"),
                work,
                new PersonIdentity(8, "55", null),
                new Proof(Instant.MAX, List.of(), List.of(), "content"),
                "grant",
                new GitLabChanges.Life(StoredWork.State.OPEN, null, null, null, null, null),
                TOKEN,
                new Standing(Instant.MAX, "standing"),
                null,
                null);
    }
}
