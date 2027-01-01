package de.tum.cit.aet.hephaestus.context.queries;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ActivityOutcomes;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemActions;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReferenceSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemReferenceSource.Preview;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ThreadDiscussion;
import de.tum.cit.aet.hephaestus.context.queries.WorkDirectoryRepository.Candidate;
import de.tum.cit.aet.hephaestus.context.queries.WorkRelationDTO.WorkRelationKind;
import de.tum.cit.aet.hephaestus.context.queries.spi.WorkDetailReader;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.security.SecurityProperties;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class AdmittedWorkServiceTest extends BaseUnitTest {
    private static final IntegrationKind TOOL =
            new IntegrationKind("QUILLROOM", IntegrationFamily.DOCUMENTATION, "Quillroom");
    private static final ItemKind KIND = new ItemKind("quillroom.document");
    private final WorkDirectoryIndex index = mock(WorkDirectoryIndex.class);
    private final PersonAct person = mock(PersonAct.class);
    private final ItemReferenceSource.Local reader = mock(ItemReferenceSource.Local.class);
    private final WorkRelations links = mock(WorkRelations.class);
    private final ActivityOutcomes outcomes = mock(ActivityOutcomes.class);
    private final ItemOrigins.References words = mock(ItemOrigins.References.class);
    private final SourceOperationManifest manifest = mock(SourceOperationManifest.class);
    private final WorkAdmission admission;
    private final List<ItemActions> actions = new ArrayList<>();
    private final AdmittedWorkService work;
    private final List<WorkDetailReader> details = new ArrayList<>();

    private final SystemSecrets secrets =
            new SystemSecrets(new SecurityProperties("k".repeat(32), null, 1, null, null, false, 100, null, false));

    AdmittedWorkServiceTest() {
        when(person.requireSelf()).thenReturn(9L);
        when(index.current(eq(4L), eq(person), anyList())).thenAnswer(call -> {
            List<Long> ids = call.getArgument(2);
            var active = new HashMap<Long, Candidate>();
            for (long id : ids) active.put(id, row(id, id == 2 ? 1L : null));
            return active;
        });
        when(manifest.kind()).thenReturn(TOOL);
        when(manifest.reviewContribution())
                .thenReturn(new IntegrationManifest.ReviewContribution(Set.of(KIND), Set.of(), Map.of()));
        var manifests = new IntegrationManifestRegistry(List.of(manifest));
        admission = new WorkAdmission(manifests, words, List.of(reader));
        work = new AdmittedWorkService(
                index,
                admission,
                manifests,
                List.of(links),
                outcomes,
                details,
                List.of(),
                actions,
                secrets,
                Clock.systemUTC());
    }

    private static Candidate row(long id, @Nullable Long parent) {
        return new Candidate(4, id, KIND.value(), TOOL.name(), new Long[] {7L}, new Long[] {parent}, null, null, null);
    }

    private static Preview preview(long connection) {
        var visible = new ProviderReference.Visible(
                "AVAILABLE",
                "native",
                KIND.value(),
                ProviderReference.Origin.connection(connection, TOOL, "https://docs.example"),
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

    @Test
    void shouldUseTheParentOfTheSelectedCopyAndDropAProofForAnUnselectedConnection() {
        var row = new Candidate(
                4, 2, KIND.value(), TOOL.name(), new Long[] {7L, 8L}, new Long[] {1L, 9L}, null, null, null);
        assertThat(row.ref().connectionId()).isNull();
        when(reader.preview(4, 9, List.of(row.ref())))
                .thenReturn(Map.of(2L, preview(8)))
                .thenReturn(Map.of(2L, preview(6)));
        var visible = admission.admit(4, 9, List.of(row)).getFirst();
        assertThat(visible.ref().connectionId()).isEqualTo(8L);
        assertThat(visible.parentId()).isEqualTo(9L);
        assertThat(admission.admit(4, 9, List.of(row))).isEmpty();
    }

    @Test
    void shouldSeekPastWithheldRowsAndBindTheLastVisiblePositionToOneReaderAndWorkspace() {
        var withheld = LongStream.range(0, WorkDirectoryIndex.BATCH)
                .mapToObj(i -> row(200 - i, null))
                .toList();
        when(index.page(4, person, Long.MAX_VALUE, null, null)).thenReturn(withheld);
        var rows = List.of(row(90, null), row(88, null), row(87, null));
        when(index.page(4, person, withheld.getLast().id(), null, null)).thenReturn(rows);
        when(reader.preview(4, 9, rows.stream().map(Candidate::ref).toList()))
                .thenReturn(Map.of(90L, preview(7), 87L, preview(7)));
        when(reader.preview(4, 9, List.of(row(90, null).ref(), row(87, null).ref())))
                .thenReturn(Map.of(90L, preview(7), 87L, preview(7)));
        when(reader.preview(4, 9, List.of(row(87, null).ref()))).thenReturn(Map.of(87L, preview(7)));
        when(reader.preview(4, 9, List.of(row(90, null).ref()))).thenReturn(Map.of(90L, preview(7)));
        var page = work.list(4, person, null, null, null, 1);
        assertThat(page.content()).extracting(AdmittedWorkItemDTO::id).containsExactly("90");
        var cursor = Objects.requireNonNull(page.nextCursor());
        assertThatThrownBy(() -> work.list(5, person, null, null, cursor, 1)).isInstanceOf(InvalidInputException.class);
        var other = mock(PersonAct.class);
        when(other.requireSelf()).thenReturn(10L);
        assertThatThrownBy(() -> work.list(4, other, null, null, cursor, 1)).isInstanceOf(InvalidInputException.class);
        var rest = rows.subList(1, 3);
        when(index.page(4, person, 90, null, null)).thenReturn(rest);
        when(reader.preview(4, 9, rest.stream().map(Candidate::ref).toList()))
                .thenReturn(Map.of(87L, preview(7)))
                .thenReturn(Map.of());
        var next = work.list(4, person, null, null, cursor, 1);
        assertThat(next.content()).extracting(AdmittedWorkItemDTO::id).containsExactly("87");
        assertThat(next.nextCursor()).isNull();
        assertThat(work.list(4, person, null, null, cursor, 1).content()).isEmpty();
        when(index.current(4, person, List.of(90L, 87L))).thenReturn(Map.of(90L, row(90, null)));
        var withdrawn = work.list(4, person, null, null, null, 1);
        assertThat(withdrawn.content()).hasSize(1);
        assertThat(withdrawn.nextCursor()).isNull();
    }

    @Test
    void shouldRequireBothEndsOfEachRelationAndBoundTheAdmittedChildren() {
        var root = row(2, 1L);
        var parent = row(1, null);
        when(index.item(4, person, 2)).thenReturn(Optional.of(root));
        when(index.item(4, person, 1)).thenReturn(Optional.of(parent));
        when(reader.preview(4, 9, List.of(root.ref())))
                .thenReturn(Map.of(2L, preview(7)))
                .thenReturn(Map.of());
        when(reader.preview(4, 9, List.of(parent.ref()))).thenReturn(Map.of(1L, preview(8)));
        var children = LongStream.rangeClosed(3, 16).mapToObj(id -> row(id, 2L)).toList();
        when(index.children(4, person, 2, Long.MAX_VALUE)).thenReturn(children);
        var admitted = new HashMap<Long, Preview>();
        for (var child : children) if (child.id() > 3) admitted.put(child.id(), preview(7));
        when(reader.preview(4, 9, children.stream().map(Candidate::ref).toList()))
                .thenReturn(admitted);
        var selected = new LinkedHashMap<Long, Candidate>();
        selected.put(root.id(), root);
        children.stream().skip(1).limit(10).forEach(child -> selected.put(child.id(), child));
        when(index.current(4, person, List.copyOf(selected.keySet()))).thenReturn(selected);
        var checked = new HashMap<>(admitted);
        checked.put(2L, preview(7));
        when(reader.preview(4, 9, selected.values().stream().map(Candidate::ref).toList()))
                .thenReturn(checked);
        var mine = new ActivityOutcomes.ActivityOutcomeDTO(
                UUID.randomUUID(), Instant.EPOCH, List.of(UUID.randomUUID()), List.of(), Map.of("MET", 1), null);
        when(outcomes.forReader(4, 9, List.of(2L))).thenReturn(Map.of(2L, mine));
        var owner = mock(ItemActions.class);
        actions.add(owner);
        when(owner.forReader(4, 9, 2))
                .thenReturn(List.of(new ItemActions.ItemAction("REQUEST_REVIEW", false, "A review runs already.")));
        var opened = work.detail(4, person, "2");
        assertThat(opened.actions())
                .containsExactly(new WorkActionDTO("REQUEST_REVIEW", false, "A review runs already."));
        assertThat(opened.outcome()).isEqualTo(mine);
        assertThat(opened.revision()).isEqualTo("r42");
        assertThat(opened.item().lastActivityAt()).isEqualTo(Instant.EPOCH);
        assertThat(opened.item().reference().itemId()).isEqualTo(opened.item().id());
        assertThat(opened.relations())
                .allSatisfy(link -> assertThat(link.item().reference().itemId())
                        .isEqualTo(link.item().id()));
        assertThat(opened.relations()).hasSize(10).allMatch(link -> link.kind() == WorkRelationKind.CHILD);
        assertThat(opened.relations().getFirst().item().id()).isEqualTo("4");
        assertThatThrownBy(() -> work.detail(4, person, "2")).isInstanceOf(EntityNotFoundException.class);
        verify(outcomes).forReader(4, 9, List.of(2L));
        // Nothing is asked about work that the reader may not open.
        verify(owner).forReader(4, 9, 2);
    }

    @Test
    void shouldWithholdLinkedAndChildWorkWhenTheirSourceAccessEndsBeforeTheResponse() {
        var root = row(9, null);
        var linked = row(8, null);
        var child = row(7, 9L);
        var reference = (ProviderReference.Visible) preview(7).reference();
        var peer = new AdmittedWorkItemDTO("8", KIND.value(), reference, Instant.EPOCH, "UPDATED");
        when(index.item(4, person, 9)).thenReturn(Optional.of(root));
        when(reader.preview(4, 9, List.of(root.ref()))).thenReturn(Map.of(9L, preview(7)));
        when(links.related(root.ref(), 9, reference, "r42", 10))
                .thenReturn(List.of(new WorkRelationDTO(WorkRelationKind.CLOSES, peer)));
        when(index.children(4, person, 9, Long.MAX_VALUE)).thenReturn(List.of(child));
        when(reader.preview(4, 9, List.of(child.ref()))).thenReturn(Map.of(7L, preview(7)));
        when(index.current(4, person, List.of(9L, 7L, 8L))).thenReturn(Map.of(9L, root, 8L, linked, 7L, child));
        when(reader.preview(4, 9, List.of(root.ref(), child.ref(), linked.ref())))
                .thenReturn(Map.of(9L, preview(7), 8L, preview(7), 7L, preview(7)))
                .thenReturn(Map.of(9L, preview(7)))
                .thenReturn(Map.of(8L, preview(7), 7L, preview(7)));
        assertThat(work.detail(4, person, "9").relations())
                .extracting(WorkRelationDTO::kind)
                .containsExactly(WorkRelationKind.CLOSES, WorkRelationKind.CHILD);
        assertThat(work.detail(4, person, "9").relations()).isEmpty();
        assertThatThrownBy(() -> work.detail(4, person, "9")).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void historyContinuesPastTheFirstHundredAndChecksTheReaderAgain() {
        var root = row(9, null);
        when(index.item(4, person, 9)).thenReturn(Optional.of(root));
        when(reader.preview(4, 9, List.of(root.ref()))).thenReturn(Map.of(9L, preview(7)));
        var events = IntStream.range(0, 128)
                .mapToObj(index ->
                        new SourceOccurrenceDTO("COMMENTED", Instant.EPOCH.minusSeconds(index), null, "Reply " + index))
                .toList();
        details.add((item, account, reference, revision) ->
                Optional.of(new WorkDetailReader.Detail(events, false, null, null, null)));
        var preview = work.detail(4, person, "9");
        assertThat(preview.history()).isEqualTo(events.subList(0, 100));
        assertThat(preview.earlier()).isTrue();
        var page = work.history(4, person, "9", "100");
        assertThat(page.content()).isEqualTo(events.subList(100, 125));
        assertThat(page.nextCursor()).isEqualTo("125");
        var last = work.history(4, person, "9", "125");
        assertThat(last.content()).isEqualTo(events.subList(125, 128));
        assertThat(last.nextCursor()).isNull();
        for (var cursor : List.of("-1", "001", "0.5", "1000000000"))
            assertThatThrownBy(() -> work.history(4, person, "9", cursor)).isInstanceOf(InvalidInputException.class);
        when(reader.preview(4, 9, List.of(root.ref())))
                .thenReturn(Map.of(9L, preview(7)))
                .thenReturn(Map.of());
        assertThatThrownBy(() -> work.history(4, person, "9", "100")).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldAskOnlyTheRequestedToolForItsContentAndCheckTheItemAgainAfterwards() {
        var root = row(9, null);
        when(index.item(4, person, 9)).thenReturn(Optional.of(root));
        when(reader.preview(4, 9, List.of(root.ref()))).thenReturn(Map.of(9L, preview(7)));
        var opened = work.open(4, person, "9", TOOL, KIND, item -> {
            assertThat(item.item()).isEqualTo(root.ref());
            assertThat(item.accountId()).isEqualTo(9);
            return Optional.ofNullable(item.revision());
        });
        assertThat(opened.content()).isEqualTo(opened.work().revision()).isEqualTo("r42");

        var asked = new ArrayList<Object>();
        for (Runnable refused : List.<Runnable>of(
                () -> work.open(4, person, "9", IntegrationKind.OUTLINE, KIND, item -> {
                    asked.add(item);
                    return Optional.of(item);
                }),
                () -> work.open(4, person, "9", TOOL, new ItemKind("docs.page"), item -> {
                    asked.add(item);
                    return Optional.of(item);
                }),
                () -> work.open(4, person, "9", TOOL, KIND, item -> Optional.empty()),
                () -> work.open(4, person, "9", TOOL, KIND, item -> {
                    when(reader.preview(4, 9, List.of(root.ref()))).thenReturn(Map.of());
                    return Optional.of("Read before the access ended");
                })))
            assertThatThrownBy(refused::run)
                    .isInstanceOf(EntityNotFoundException.class)
                    .hasMessage("This work is unavailable.");
        assertThat(asked).isEmpty();
    }

    @Test
    void shouldNeverUseARevokedPreviewToProveAnotherPage() {
        var rows = List.of(row(9, null), row(8, null));
        when(index.page(4, person, Long.MAX_VALUE, null, null)).thenReturn(rows);
        when(reader.preview(4, 9, rows.stream().map(Candidate::ref).toList()))
                .thenReturn(Map.of(9L, preview(7), 8L, preview(7)))
                .thenReturn(Map.of(9L, preview(7)));
        var page = work.list(4, person, null, null, null, 1);
        assertThat(page.content()).extracting(AdmittedWorkItemDTO::id).containsExactly("9");
        assertThat(page.nextCursor()).isNull();
    }

    @Test
    void shouldOpenOnlyTheCurrentDiscussionOfAnAdmittedItemAndKeepMissingObservationsAbsent() {
        var item = row(7, null);
        var ref = item.ref();
        when(index.page(4, person, Long.MAX_VALUE, null, null)).thenReturn(List.of(item));
        when(index.item(4, person, 7)).thenReturn(Optional.of(item));
        when(reader.preview(4, 9, List.of(ref))).thenReturn(Map.of(7L, preview(7)));
        var messages = mock(ThreadDiscussion.class);
        when(manifest.reader(KIND)).thenReturn(Optional.of(messages));
        when(messages.supports(ref)).thenReturn(false, true);
        var absent = new ThreadDiscussion.Message("1", Instant.EPOCH, false, false, "A", "", null, null, null);
        var empty = new ThreadDiscussion.Message(
                "2",
                Instant.EPOCH,
                true,
                true,
                "B",
                "Text",
                new ThreadDiscussion.Details(Instant.EPOCH, Map.of(), List.of()),
                null,
                null);
        var observed = new ThreadDiscussion.Message(
                "3",
                Instant.EPOCH,
                true,
                false,
                "A",
                "Reply",
                new ThreadDiscussion.Details(
                        Instant.EPOCH, Map.of("ok", 2), List.of(new ThreadDiscussion.Attachment("text", 12, null))),
                null,
                null);
        when(messages.current(4, 9, ref))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(new ThreadDiscussion.Discussion("1", List.of(), true)))
                .thenReturn(Optional.of(new ThreadDiscussion.Discussion("1", List.of(absent, empty, observed), true)));
        assertThat(work.list(4, person, null, null, null, 20).content()).hasSize(1);
        var silent = work.detail(4, person, "7");
        assertThat(silent.discussion()).isNull();
        // No owner of actions runs here, and an empty list would say that nothing can be done.
        assertThat(silent.actions()).isNull();
        assertThat(work.detail(4, person, "7").discussion()).isNull();
        assertThat(work.detail(4, person, "7").discussion()).isNull();
        var result = Objects.requireNonNull(work.detail(4, person, "7").discussion());
        assertThat(result.partial()).isTrue();
        assertThat(result.messages()).hasSize(3);
        assertThat(result.messages().getFirst().text()).isEmpty();
        assertThat(result.messages().getFirst().details()).isNull();
        assertThat(Objects.requireNonNull(result.messages().get(1).details()).files())
                .isEmpty();
        var details = Objects.requireNonNull(result.messages().getLast().details());
        assertThat(details.reactions()).containsEntry("ok", 2);
        assertThat(details.files().getFirst().bytes()).isEqualTo(12);
        when(index.current(4, person, List.of(7L))).thenReturn(Map.of());
        assertThatThrownBy(() -> work.detail(4, person, "7")).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldWithholdASubmissionReplacedBetweenAdmissionAndTheResponse() {
        var kind = ItemKind.CAPTURED_BOARD;
        var original = new Candidate(
                4, 101, kind, null, new Long[0], new Long[0], UUID.randomUUID(), Instant.EPOCH, "Earlier");
        var changed =
                new Candidate(4, 101, kind, null, new Long[0], new Long[0], UUID.randomUUID(), Instant.EPOCH, "Later");
        when(words.submission(kind))
                .thenReturn(Optional.of(new ItemOrigins.Submission(
                        "submission:DRAW", "DRAW", "Draw", new ItemOrigins.Name("board", "boards"))));
        when(index.page(4, person, Long.MAX_VALUE, null, null)).thenReturn(List.of(original));
        when(index.current(4, person, List.of(101L)))
                .thenReturn(Map.of(101L, original))
                .thenReturn(Map.of(101L, changed));
        assertThat(work.list(4, person, null, null, null, 20).content())
                .singleElement()
                .satisfies(item -> assertThat(item.reference().title()).isEqualTo("Earlier"));
        assertThat(work.list(4, person, null, null, null, 20).content()).isEmpty();
    }
}
