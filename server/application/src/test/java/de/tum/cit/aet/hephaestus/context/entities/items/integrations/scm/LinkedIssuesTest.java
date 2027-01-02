package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.IssueMentions;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture.IssueMentions.Occurrence;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredChange;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class LinkedIssuesTest extends BaseUnitTest {
    private static final long CHANGE = 3;
    private static final long REPOSITORY = 7;
    private static final long PARENT_ITEM = 71L;
    private static final ItemSnapshot PULL = snapshot(ScmItemEvents.PULL_REQUEST);
    private static final ItemSnapshot MERGE = snapshot(ScmItemEvents.MERGE_REQUEST);

    private static ItemSnapshot snapshot(ItemKind kind) {
        return new ItemSnapshot(
                new ItemRef(1, 2, kind, 5L), new ItemVersion("revision", null), null, Map.of(), List.of(), mock());
    }

    private static final SourceUsePurpose PURPOSE = SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW;

    private final StoredWorkReader stored = mock(StoredWorkReader.class);
    private final ChangeDiscussion discussions = mock(ChangeDiscussion.class);
    private final ScmItemService items = mock(ScmItemService.class);
    private final ScmCaptureConsent consent = mock(ScmCaptureConsent.class);
    private final ItemIndexService index = mock();
    private final LinkedIssues linked = new LinkedIssues(stored, discussions, items, index, consent);
    private final ProviderUser ada = user(55);
    private @Nullable Integer listed;
    private final ProviderUser declined = user(56);

    @BeforeEach
    void setUp() {
        when(index.parentId(any(ItemRef.class))).thenReturn(Optional.of(PARENT_ITEM));
        when(consent.mayRead(eq(ada), any())).thenReturn(true);
    }

    @Test
    void readsWhatEachIssueSaysAndNamesWhatIsNotKnown() {
        var closed = issue(12, "Read a file twice", ada);
        when(stored.closedBy(MERGE.item())).thenReturn(List.of(closed));
        var branch = new Occurrence("source_branch", 0, 3, 12, true);
        names(new IssueMentions(
                numbers(12, 20, 30, 40),
                List.of(branch),
                List.of(new IssueMentions.Elsewhere("acme/docs#4", false)),
                true));
        var mentioned = List.of(issue(20, "Private words", declined), issue(30, "Confidential", ada));
        when(stored.issues(REPOSITORY, List.of(20, 30, 40))).thenReturn(mentioned);
        admits(MERGE, ScmItemEvents.WORK_ITEM, 12, 20);

        var read = read(IdentityProviderType.GITLAB, true, true);

        assertThat(read.items())
                .extracting(LinkedIssues.Item::number, LinkedIssues.Item::how, LinkedIssues.Item::leftOut)
                .containsExactly(tuple(12, "closesOnMerge", false), tuple(20, "mentions", true));
        // The person who may not see issue 30 cannot tell it from issue 40, which nobody stored.
        assertThat(read.unresolved()).containsExactly(30, 40);
        assertThat(read.texts())
                .containsExactly(new LinkedIssues.Text(
                        12, "# Read a file twice\n\nIt fails.", new PersonIdentity(8, "55", null)));
        assertThat(read.related()).containsExactly(PARENT_ITEM, 1012L, 1020L);
        assertThat(read.references()).containsExactly(new Occurrence("headBranch", 0, 3, 12, true));
        assertThat(read.gaps())
                .containsExactly(
                        "Issues that GitLab links to this change and that Hephaestus has not read",
                        "2 issues that this change names and that Hephaestus has not read",
                        "1 issue that Hephaestus may not read");
        assertThat(JsonMapper.builder().build().writeValueAsString(read))
                .doesNotContain("Private words", "Confidential", "serverId");
    }

    @Test
    void countsWhatTheProviderListsAndTheRecordDoesNotHave() {
        names(new IssueMentions(Set.of(), List.of(), List.of(), true));
        listed = 0;
        assertThat(read(IdentityProviderType.GITLAB, true, true).gaps()).isEmpty();

        var readable = issue(12, "Read a file twice", ada);
        when(stored.closedBy(MERGE.item())).thenReturn(List.of(readable));
        admits(MERGE, ScmItemEvents.WORK_ITEM, 12);
        listed = 1;
        assertThat(read(IdentityProviderType.GITLAB, true, true).gaps()).isEmpty();
        listed = 3;
        var unstored = read(IdentityProviderType.GITLAB, true, true);
        assertThat(unstored.gaps())
                .containsExactly("2 issues that GitLab links to this change and that Hephaestus has not read");

        // The third issue is stored now, but this purpose may not read it.
        var refused = issue(13, "Confidential", ada);
        when(stored.closedBy(MERGE.item())).thenReturn(List.of(readable, refused));
        assertThat(read(IdentityProviderType.GITLAB, true, true)).isEqualTo(unstored);
        assertThat(read(IdentityProviderType.GITLAB, false, true).gaps()).noneMatch(gap -> gap.contains("3"));
    }

    @Test
    void looksUpNoIssueForAReaderWhoMayNotReadIssues() {
        when(stored.closedBy(MERGE.item())).thenReturn(List.of(issue(12, "Read a file twice", ada)));
        names(new IssueMentions(numbers(20), List.of(), List.of(), true));

        var read = read(IdentityProviderType.GITLAB, false, true);

        assertThat(read.items()).isEmpty();
        assertThat(read.unresolved()).containsExactly(20);
        assertThat(read.related()).isEmpty();
        assertThat(read.gaps())
                .contains("The issues of this repository, which this reader may not read on GitLab")
                .noneMatch(gap -> gap.contains("12"));
        verifyNoInteractions(stored);
    }

    @Test
    void knowsThatANumberIsAPullRequestWhereBothShareOneSequence() {
        names(new IssueMentions(numbers(12), List.of(), List.of(), true));
        when(stored.changesNumbered(REPOSITORY, List.of(12))).thenReturn(Map.of(12, 112L));
        admits(PULL, ScmItemEvents.PULL_REQUEST, 12);

        var read = read(IdentityProviderType.GITHUB, true, true);

        assertThat(read.items()).singleElement().satisfies(item -> {
            assertThat(item.change()).isTrue();
            assertThat(item.title()).isNull();
        });
        assertThat(read.unresolved()).isEmpty();
        assertThat(read.related()).containsExactly(PARENT_ITEM, 1012L);
    }

    @Test
    void dropsOnlyTheUnreadListOfTheProviderOnceItIsConfirmed() {
        names(new IssueMentions(Set.of(), List.of(), List.of(), true));
        var unread = read(IdentityProviderType.GITHUB, true, true);
        assertThat(unread.gaps())
                .containsExactly("Issues that GitHub links to this change and that Hephaestus has not read");
        assertThat(unread.closing()).isEmpty();
        assertThat(unread.withClosingConfirmed().gaps()).isEmpty();

        // The provider cannot confirm for a reader who may not read issues.
        var refused = read(IdentityProviderType.GITHUB, false, true);
        assertThat(refused.listUnread()).isFalse();
        assertThat(refused.withClosingConfirmed()).isEqualTo(refused);

        // The mirror lost the commits, so the messages are not known.
        when(items.issueMentions(any(ItemSnapshot.class), eq(true))).thenReturn(Optional.empty());
        when(items.issueMentions(any(ItemSnapshot.class), eq(false)))
                .thenReturn(Optional.of(new IssueMentions(Set.of(), List.of(), List.of(), false)));
        var withoutCommits = read(IdentityProviderType.GITHUB, true, true);
        assertThat(withoutCommits.withClosingConfirmed().gaps())
                .containsExactly("Issues that only the commit messages name");
        // A list that sync read leaves nothing to confirm, so no other gap may go in its place.
        listed = 0;
        var synced = read(IdentityProviderType.GITLAB, true, true);
        assertThat(synced.gaps()).containsExactly("Issues that only the commit messages name");
        assertThat(synced.withClosingConfirmed()).isEqualTo(synced);
        listed = null;

        when(items.issueMentions(any(ItemSnapshot.class), eq(false))).thenReturn(Optional.empty());
        assertThat(read(IdentityProviderType.GITHUB, true, true).gaps())
                .contains("Issues that the words of this change name");
    }

    private LinkedIssues.Linked read(IdentityProviderType type, boolean issuesReadable, boolean codeReadable) {
        var provider = new IdentityProviderLookup.Provider(8, type, "https://code.example.test");
        var pinned = type == IdentityProviderType.GITLAB ? MERGE : PULL;
        return linked.read(pinned, change(), provider, PURPOSE, issuesReadable, codeReadable);
    }

    private void names(IssueMentions mentions) {
        when(items.issueMentions(any(ItemSnapshot.class), anyBoolean())).thenReturn(Optional.of(mentions));
    }

    private void admits(ItemSnapshot pinned, ItemKind kind, int... numbers) {
        when(discussions.admitted(eq(pinned.item()), eq(kind), eq(PARENT_ITEM), any(), eq(PURPOSE)))
                .thenAnswer(call -> {
                    var admitted = new HashMap<Long, ItemRef>();
                    for (int number : numbers) admitted.put(100L + number, new ItemRef(1, 1000 + number, kind, 5L));
                    return admitted;
                });
    }

    /** In the order that a text names them. */
    private static Set<Integer> numbers(Integer... numbers) {
        return new LinkedHashSet<>(List.of(numbers));
    }

    private StoredChange change() {
        return new StoredChange(
                work(CHANGE, 1, "Close files", StoredWork.State.OPEN, ada),
                null,
                null,
                null,
                null,
                false,
                false,
                null,
                null,
                null,
                null,
                listed,
                List.of());
    }

    private static StoredIssue issue(int number, String title, ProviderUser author) {
        return new StoredIssue(
                work(100L + number, number, title, StoredWork.State.OPEN, author), null, null, false, null);
    }

    private static StoredWork work(long id, int number, String title, StoredWork.State state, ProviderUser author) {
        return new StoredWork(
                id,
                id,
                new StoredRepository(REPOSITORY, 8, 90, "acme/app", null, null),
                number,
                null,
                title,
                "It fails.",
                state,
                author,
                List.of(),
                List.of(),
                null,
                false,
                null,
                null,
                null,
                null,
                null);
    }

    private static ProviderUser user(long nativeId) {
        var user = new ProviderUser();
        user.setId(nativeId);
        user.setNativeId(nativeId);
        user.setServerId(8L);
        return user;
    }
}
