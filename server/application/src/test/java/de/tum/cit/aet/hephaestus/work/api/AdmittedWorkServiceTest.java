package de.tum.cit.aet.hephaestus.work.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.security.SecurityProperties;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityPeopleRangeParams;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityService;
import de.tum.cit.aet.hephaestus.work.activity.overview.ActivityTeamAccess;
import de.tum.cit.aet.hephaestus.work.activity.overview.ScmWorkDetail;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.SourceActivityDTO;
import de.tum.cit.aet.hephaestus.work.api.SourceActivityService.Filters;
import de.tum.cit.aet.hephaestus.work.api.WorkDirectoryRepository.Candidate;
import de.tum.cit.aet.hephaestus.work.api.WorkRelationDTO.WorkRelationKind;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ActivityOutcomes;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemActions;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemReferenceSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemReferenceSource.Preview;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader.Entry;
import de.tum.cit.aet.hephaestus.work.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.work.spi.SourceOperationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ThreadDiscussion;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.LongStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class AdmittedWorkServiceTest extends BaseUnitTest {
    private static final IntegrationKind TOOL =
            new IntegrationKind("QUILLROOM", IntegrationFamily.DOCUMENTATION, "Quillroom");
    private static final ItemKind KIND = new ItemKind("docs.document");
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
                List.of(),
                List.of(),
                actions,
                secrets,
                Clock.systemUTC());
    }

    private static Candidate row(long id, @Nullable Long parent) {
        return new Candidate(4, id, KIND.value(), id + 1000, parent, 7L, TOOL.name(), null, null, null);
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
    void shouldSeekPastWithheldRowsAndBindTheLastVisiblePositionToOneReaderAndWorkspace() {
        var withheld = LongStream.range(0, WorkDirectoryIndex.BATCH)
                .mapToObj(i -> row(200 - i, null))
                .toList();
        when(index.page(4, person, Long.MAX_VALUE, null, null)).thenReturn(withheld);
        var rows = List.of(row(90, null), row(88, null), row(87, null));
        when(index.page(4, person, withheld.getLast().id(), null, null)).thenReturn(rows);
        when(reader.preview(4, 9, rows.stream().map(Candidate::ref).toList()))
                .thenReturn(Map.of(90L, preview(7), 88L, preview(8), 87L, preview(7)));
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
                .thenReturn(Map.of(88L, preview(8), 87L, preview(7)))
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
        when(index.children(4, person, 2, 7, Long.MAX_VALUE)).thenReturn(children);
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
        when(index.children(4, person, 9, 7, Long.MAX_VALUE)).thenReturn(List.of(child));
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
        var original = new Candidate(4, 101, kind, 45L, null, null, null, UUID.randomUUID(), Instant.EPOCH, "Earlier");
        var changed = new Candidate(4, 101, kind, 45L, null, null, null, UUID.randomUUID(), Instant.EPOCH, "Later");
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

    @Test
    void shouldMergeReadersAfterAdmissionAndPinRangeAndFiltersAcrossTiedPages() {
        var clock = mock(Clock.class);
        var end = Instant.parse("2026-03-10T00:00:00Z");
        when(clock.instant()).thenReturn(end, end.plusSeconds(60));
        var range = new ActivityPeopleRangeParams("30d", null, null);
        var at = end.minusSeconds(30);
        var other = ProviderReference.Origin.connection(8, TOOL, "https://docs.example")
                .person("1", null, "Other", null);
        var occurrence = new SourceOccurrenceDTO("REVISED", at, other, "Detail only");
        var hidden = new Entry(row(11, null).ref(), null, List.of(occurrence));
        var newer = new Entry(row(10, null).ref(), other, List.of(occurrence), Map.of("REVISED", 21));
        var older = new Entry(row(7, null).ref(), null, List.of(occurrence));
        var firstReader = mock(SourceActivityReader.class);
        var secondReader = mock(SourceActivityReader.class);
        var window = range.resolve(Clock.fixed(end, ZoneOffset.UTC), () -> null);
        var first = new SourceActivityReader.Query(4, 9, window, true, "7", null, 2);
        var next =
                new SourceActivityReader.Query(4, 9, window, true, "7", new SourceActivityReader.Position(at, 10), 2);
        when(firstReader.activity(first)).thenReturn(List.of(older));
        when(secondReader.activity(first)).thenReturn(List.of(hidden, newer));
        when(firstReader.activity(next)).thenReturn(List.of(older));
        when(secondReader.activity(next)).thenReturn(List.of());
        when(reader.preview(eq(4L), eq(9L), anyList()))
                .thenReturn(Map.of(11L, preview(8), 10L, preview(7), 7L, preview(7)));
        var mine = new ActivityOutcomes.ActivityOutcomeDTO(
                UUID.randomUUID(), at, List.of(UUID.randomUUID()), List.of(), Map.of("MET", 1), null);
        when(outcomes.forReader(4, 9, List.of(10L, 7L))).thenReturn(Map.of(10L, mine));
        var service = new SourceActivityService(
                mock(ActivityTeamAccess.class),
                mock(ActivityService.class),
                mock(ScmWorkDetail.class),
                List.of(firstReader, secondReader),
                List.of(),
                List.of(),
                index,
                work,
                admission,
                outcomes,
                secrets,
                clock);
        var page = service.page(4, person, new Filters(range, true, "7"), null, 1);
        assertThat(page.content()).singleElement().satisfies(item -> {
            assertThat(item.itemId()).isEqualTo("10");
            assertThat(item.reference().itemId()).isEqualTo(item.itemId());
            assertThat(item.participants()).isNull();
            assertThat(item.replyCount()).isNull();
            assertThat(item.author()).isNull();
            assertThat(item.occurrences()).containsExactly(new SourceOccurrenceDTO("REVISED", at, null, null));
            assertThat(item.actions()).containsExactly(new SourceActivityDTO.SourceActionDTO("REVISED", 21));
            assertThat(item.omitted()).isEqualTo(20);
            assertThat(item.outcome()).isEqualTo(mine);
        });
        String cursor = Objects.requireNonNull(page.nextCursor());
        var another = mock(PersonAct.class);
        when(another.requireSelf()).thenReturn(10L);
        assertThatThrownBy(() -> service.page(4, person, new Filters(range, true, "7", "team"), cursor, 1))
                .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> service.page(4, another, new Filters(range, true, "7"), cursor, 1))
                .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> service.page(5, person, new Filters(range, true, "7"), cursor, 1))
                .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> service.page(4, person, new Filters(range, false, "7"), cursor, 1))
                .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> service.page(4, person, new Filters(range, true, "8"), cursor, 1))
                .isInstanceOf(InvalidInputException.class);
        assertThatThrownBy(() -> service.page(
                        4, person, new Filters(new ActivityPeopleRangeParams("all", null, null), true, "7"), cursor, 1))
                .isInstanceOf(InvalidInputException.class);
        var rest = service.page(4, person, new Filters(range, true, "7"), cursor, 1);
        assertThat(rest.content()).extracting(SourceActivityDTO::itemId).containsExactly("7");
        assertThat(rest.nextCursor()).isNull();
        verify(secondReader, times(2)).activity(next);
    }

    @Test
    void shouldCountEveryAdmittedDayBeyondTheHistoryAndPageLimitsAndSeparateThePreviousPeriod() {
        var end = Instant.parse("2026-03-10T00:00:00Z");
        var range = new ActivityPeopleRangeParams("30d", null, end);
        var source = mock(SourceActivityReader.class);
        var latest = new SourceOccurrenceDTO("REVISED", end.minusSeconds(1), null, null);
        var earlier = new SourceOccurrenceDTO("PUBLISHED", end.minusSeconds(86401), null, null);
        var previous = new SourceOccurrenceDTO("PUBLISHED", end.minusSeconds(30 * 86400 + 1), null, null);
        when(source.activity(any())).thenAnswer(call -> {
            SourceActivityReader.Query query = call.getArgument(0);
            assertThat(query.own()).isTrue();
            assertThat(query.source()).isEqualTo("7");
            assertThat(query.daily()).isTrue();
            if (query.range().to().equals(end)) {
                if (query.before() != null)
                    return List.of(new Entry(row(3, null).ref(), null, List.of(earlier)));
                return LongStream.range(0, query.limit())
                        .mapToObj(n -> new Entry(
                                row(110 - n, null).ref(),
                                null,
                                List.of(latest),
                                Map.of("REVISED", 21),
                                null,
                                Map.of(SourceActivityReader.Day.of(latest), 21),
                                null))
                        .toList();
            }
            assertThat(query.range().to()).isEqualTo(end.minusSeconds(30 * 86400));
            return List.of(new Entry(row(3, null).ref(), null, List.of(previous)));
        });
        when(reader.preview(eq(4L), eq(9L), anyList())).thenAnswer(call -> {
            List<ItemRef> refs = call.getArgument(2);
            var found = new HashMap<Long, Preview>();
            for (var ref : refs) found.put(ref.itemId(), preview(7));
            return found;
        });
        var service = new SourceActivityService(
                mock(ActivityTeamAccess.class),
                mock(ActivityService.class),
                mock(ScmWorkDetail.class),
                List.of(source),
                List.of(),
                List.of(),
                index,
                work,
                admission,
                outcomes,
                secrets,
                Clock.systemUTC());
        var summary = service.summary(4, person, new Filters(range, true, "7"));
        assertThat(summary.current().counts())
                .extracting(row -> row.count())
                .containsExactly(1L, 21L * WorkDirectoryIndex.BATCH);
        assertThat(Objects.requireNonNull(summary.previous()).counts())
                .singleElement()
                .satisfies(count -> {
                    assertThat(count.kind()).isEqualTo("PUBLISHED");
                    assertThat(count.count()).isEqualTo(1L);
                });
        assertThatThrownBy(
                        () -> new Entry(row(3, null).ref(), null, List.of(latest), Map.of("REVISED", 21)).dailyCounts())
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldOmitWithdrawnWorkAndLinksAndNeverUseThePreviewDateForActivity() {
        var end = Instant.parse("2026-03-10T00:00:00Z");
        var range = new ActivityPeopleRangeParams("all", null, end);
        var visible = row(9, null);
        var withdrawn = row(8, null);
        var source = mock(SourceActivityReader.class);
        var latest = new SourceOccurrenceDTO("PUBLISHED", end.minusSeconds(1), null, null);
        when(source.activity(any()))
                .thenReturn(List.of(
                        new Entry(
                                row(12, null).ref(), null, List.of(new SourceOccurrenceDTO("FUTURE", end, null, null))),
                        new Entry(row(11, null).ref(), null, List.of()),
                        new Entry(row(10, null).ref(), null, List.of(latest), "old"),
                        new Entry(visible.ref(), null, List.of(latest)),
                        new Entry(withdrawn.ref(), null, List.of(latest))));
        when(reader.preview(eq(4L), eq(9L), anyList()))
                .thenReturn(Map.of(10L, preview(7), 9L, preview(7), 8L, preview(7), 5L, preview(7)));
        var relations = mock(WorkRelations.class);
        var target = new AdmittedWorkItemDTO(
                "5", KIND.value(), (ProviderReference.Visible) preview(7).reference(), Instant.EPOCH, "UPDATED");
        when(relations.related(eq(4L), eq(9L), anyList()))
                .thenReturn(Map.of(9L, List.of(new WorkRelationDTO(WorkRelationKind.CHILD, target))));
        when(index.current(4, person, List.of(9L, 8L, 5L)))
                .thenReturn(Map.of(9L, visible))
                .thenReturn(Map.of(9L, visible, 5L, row(5L, null)));
        var service = new SourceActivityService(
                mock(ActivityTeamAccess.class),
                mock(ActivityService.class),
                mock(ScmWorkDetail.class),
                List.of(source),
                List.of(),
                List.of(relations),
                index,
                work,
                admission,
                outcomes,
                secrets,
                Clock.systemUTC());
        var page = service.page(4, person, new Filters(range, false, null), null, 3);
        assertThat(page.content()).singleElement().satisfies(item -> {
            assertThat(item.itemId()).isEqualTo("9");
            assertThat(item.occurrences()).containsExactly(latest);
            assertThat(item.hasLinkedWork()).isFalse();
        });
        assertThat(page.nextCursor()).isNull();
        assertThat(service.page(4, person, new Filters(range, false, null), null, 3)
                        .content()
                        .getFirst()
                        .hasLinkedWork())
                .isTrue();
    }
}
