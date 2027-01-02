package de.tum.cit.aet.hephaestus.context.queries;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReferenceSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReferenceSource.Batch;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReferenceSource.Preview;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.context.queries.WorkDirectoryRepository.Candidate;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.LongStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class OpenableWorkTest extends BaseUnitTest {
    private static final IntegrationKind TOOL =
            new IntegrationKind("QUILLROOM", IntegrationFamily.DOCUMENTATION, "Quillroom");
    private static final ItemKind KIND = new ItemKind("quillroom.document");
    private static final long WORKSPACE = 4;
    private static final long READER = 9;

    private final StandingWorkspaceAccess members = mock(StandingWorkspaceAccess.class);
    private final OpenableWork.Rows rows = mock(OpenableWork.Rows.class);
    private final SourceOperationManifest manifest = mock(SourceOperationManifest.class);
    private final ItemOrigins.References words = mock(ItemOrigins.References.class);
    private final Set<Long> stored = new HashSet<>(Set.of(1L, 2L, 3L));
    private final Set<Long> toolShows = new HashSet<>();

    @BeforeEach
    void aMemberOfAConnectedTool() {
        when(manifest.kind()).thenReturn(TOOL);
        when(manifest.reviewContribution())
                .thenReturn(new IntegrationManifest.ReviewContribution(Set.of(KIND), Set.of(), Map.of()));
        when(members.isMember(WORKSPACE, READER)).thenReturn(true);
        when(rows.current(anyLong(), anyLong(), anyList()))
                .thenAnswer(call -> call.<List<Long>>getArgument(2).stream()
                        .filter(id -> stored.contains(id) && call.getArgument(0, Long.class) == WORKSPACE)
                        .map(OpenableWorkTest::row)
                        .toList());
    }

    @Test
    void shouldOpenOnlyTheItemsThatTheToolShowsThisMember() {
        toolShows.add(2L);
        var opening = local().open(WORKSPACE, READER, List.of(1L, 2L, 77L));
        assertThat(opening.items()).containsExactly(2L);
        assertThat(opening.revisions()).isEqualTo(Map.of(2L, "r42"));
        assertThat(opening.recheck()).containsExactly(2L);
    }

    @Test
    void aQuoteRequiresTheExactImportOnBothPasses() {
        var both = new Candidate(
                WORKSPACE, 1, KIND.value(), TOOL.name(), new Long[] {6L, 7L}, new Long[] {12L, 13L}, null, null, null);
        when(rows.current(WORKSPACE, READER, List.of(1L))).thenReturn(List.of(both));
        toolShows.add(1L);
        var work = local();
        assertThat(work.through(WORKSPACE, READER, null, List.of(1L)).items()).isEmpty();
        assertThat(work.through(WORKSPACE, READER, 6L, List.of(1L)).items()).isEmpty();
        assertThat(work.through(WORKSPACE, READER, 8L, List.of(1L)).items()).isEmpty();
        var opened = work.through(WORKSPACE, READER, 7L, List.of(1L));
        assertThat(opened.items()).containsExactly(1L);
        assertThat(opened.recheck()).containsExactly(1L);
        when(rows.current(WORKSPACE, READER, List.of(1L)))
                .thenReturn(List.of(both.through(6L).orElseThrow()));
        assertThat(opened.recheck()).isEmpty();
    }

    @Test
    void shouldOpenNothingForAnAccountThatIsNoMemberOrInAnotherWorkspace() {
        var tool = mock(ItemReferenceSource.Local.class);
        assertThat(openable(tool).open(WORKSPACE, 10, List.of(1L)).items()).isEmpty();
        when(members.isMember(5, READER)).thenReturn(true);
        assertThat(openable(tool).open(5, READER, List.of(1L)).items()).isEmpty();
        verifyNoInteractions(tool);
    }

    @Test
    void shouldOpenEachItemOfALongList() {
        LongStream.rangeClosed(1, WorkDirectoryIndex.BATCH + 5L).forEach(id -> {
            stored.add(id);
            toolShows.add(id);
        });
        var opening = local().open(WORKSPACE, READER, List.copyOf(stored));
        assertThat(opening.items()).isEqualTo(stored);
        assertThat(opening.recheck()).isEqualTo(stored);
    }

    @Test
    void shouldDropAnItemOnTheRecheckWhenItsAccessItsRowOrTheMembershipEnded() {
        toolShows.addAll(Set.of(1L, 2L, 3L));
        var opening = local().open(WORKSPACE, READER, List.of(1L, 2L, 3L));
        toolShows.remove(1L);
        stored.remove(2L);
        assertThat(opening.recheck()).containsExactly(3L);
        when(members.isMember(WORKSPACE, READER)).thenReturn(false);
        assertThat(opening.recheck()).isEmpty();
    }

    @Test
    void shouldKeepLiveWorkOnlyWhileTheProofOfTheFirstCheckHolds() {
        var proof = mock(Batch.class);
        var live = mock(ItemReferenceSource.Live.class);
        when(live.authorize(WORKSPACE, READER, List.of(row(1).ref()))).thenReturn(proof);
        when(proof.recheck()).thenReturn(Map.of(1L, preview())).thenReturn(Map.of());
        var opening = openable(live).open(WORKSPACE, READER, List.of(1L));
        assertThat(opening.items()).containsExactly(1L);
        assertThat(opening.recheck()).isEmpty();
    }

    @Test
    void shouldOpenSubmittedWorkForItsSenderAndAskNoTool() {
        var tool = mock(ItemReferenceSource.Local.class);
        when(words.submission("design.board"))
                .thenReturn(Optional.of(new ItemOrigins.Submission(
                        "submission:DRAW", "DRAW", "Draw", new ItemOrigins.Name("board", "boards"))));
        when(rows.current(WORKSPACE, READER, List.of(8L)))
                .thenReturn(List.of(new Candidate(
                        WORKSPACE,
                        8,
                        "design.board",
                        null,
                        new Long[0],
                        new Long[0],
                        UUID.randomUUID(),
                        Instant.EPOCH,
                        "Mine")));
        assertThat(openable(tool).open(WORKSPACE, READER, List.of(8L)).items()).containsExactly(8L);
        assertThat(openable(tool).through(WORKSPACE, READER, null, List.of(8L)).items())
                .containsExactly(8L);
        assertThat(openable(tool).through(WORKSPACE, READER, 7L, List.of(8L)).items())
                .isEmpty();
        assertThat(openable(tool).open(WORKSPACE, READER, List.of()).items()).isEmpty();
        verifyNoInteractions(tool);
    }

    private OpenableWork local() {
        var tool = mock(ItemReferenceSource.Local.class);
        when(tool.preview(anyLong(), anyLong(), anyCollection())).thenAnswer(call -> {
            Collection<ItemRef> asked = call.getArgument(2);
            return asked.stream()
                    .map(ItemRef::itemId)
                    .filter(toolShows::contains)
                    .collect(Collectors.toMap(id -> id, id -> preview(), (left, right) -> left, HashMap::new));
        });
        return openable(tool);
    }

    private OpenableWork openable(ItemReferenceSource tool) {
        return new OpenableWork(
                members,
                rows,
                new WorkAdmission(new IntegrationManifestRegistry(List.of(manifest)), words, List.of(tool)));
    }

    private static Candidate row(long id) {
        return new Candidate(
                WORKSPACE, id, KIND.value(), TOOL.name(), new Long[] {7L}, new Long[] {null}, null, null, null);
    }

    private static Preview preview() {
        var visible = new ProviderReference.Visible(
                "AVAILABLE",
                "native",
                KIND.value(),
                ProviderReference.Origin.connection(7L, TOOL, "https://docs.example"),
                new ProviderReference.Noun("page", "pages"),
                null,
                "Visible page",
                null,
                null,
                null,
                null,
                null,
                null);
        return new Preview(visible, Instant.EPOCH, "r42", "UPDATED");
    }
}
