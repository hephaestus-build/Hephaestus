package de.tum.cit.aet.hephaestus.work.submission.capture;

import static de.tum.cit.aet.hephaestus.work.spi.ItemKind.CAPTURED_BOARD;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.contract.ItemOrigins;
import de.tum.cit.aet.hephaestus.work.integrations.figma.adapter.FigmaSelectionIndexer;
import de.tum.cit.aet.hephaestus.work.spi.FigJamDetailDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.work.spi.SnapshotBoard;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader;
import de.tum.cit.aet.hephaestus.work.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkActivityReader;
import de.tum.cit.aet.hephaestus.work.spi.WorkDetailReader;
import de.tum.cit.aet.hephaestus.work.submission.adapter.CapturedBoardDescriptor;
import de.tum.cit.aet.hephaestus.work.submission.capture.CapturedWorkRepository.Submission;
import de.tum.cit.aet.hephaestus.work.submission.document.SubmittedDocuments;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkSources;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** A submission proves who sent the selection. It says nothing about who made the board or its notes. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
class FigJamWorkReader implements SourceActivityReader, WorkDetailReader, WorkSources, WorkActivityReader {
    private static final ProviderReference.Origin ORIGIN = ProviderReference.Origin.submission(IntegrationKind.FIGMA);
    private static final String SUBMITTED = "SUBMITTED";

    private final CapturingMembers members;
    private final CapturedWorkRepository captures;
    private final FigmaSelectionIndexer indexer;
    private final ItemOrigins.References references;
    private final Clock clock;

    @Override
    public List<ProviderReference.Origin> forMember(long workspaceId, long accountId) {
        return sender(workspaceId, accountId).isPresent()
                        && captures.hasSubmissions(workspaceId, accountId, CAPTURED_BOARD)
                ? List.of(ORIGIN)
                : List.of();
    }

    private Optional<ProviderReference.Visible> sender(long workspaceId, long accountId) {
        if (references
                .submission(CAPTURED_BOARD)
                .filter(source -> source.sourceKey().equals(ORIGIN.sourceKey()))
                .isEmpty()) return Optional.empty();
        var act = PersonAct.fromPrincipal();
        if (act.requireSelf() != accountId) return Optional.empty();
        var account = members.requireSender(act, workspaceId);
        return Optional.of(ORIGIN.person(Long.toString(account.id()), null, account.displayName(), null));
    }

    @Override
    public List<Entry> activity(Query query) {
        if (query.source() != null && !ORIGIN.sourceKey().equals(query.source())) return List.of();
        if (query.team() != null && !query.team().accountIds().contains(query.accountId())) return List.of();
        var actor = sender(query.workspaceId(), query.accountId());
        if (actor.isEmpty()) return List.of();
        var before = query.before();
        // Both views are private to the sender, even when several people submitted the same board.
        var rows = captures.activity(
                query.workspaceId(),
                query.accountId(),
                CAPTURED_BOARD,
                new CapturedWorkRepository.Window(
                        query.range().from(),
                        query.range().to(),
                        before == null ? query.range().to() : before.at(),
                        before == null ? Long.MAX_VALUE : before.itemId(),
                        query.limit(),
                        query.daily()));
        var boards = rows.stream()
                .collect(Collectors.groupingBy(Submission::itemId, LinkedHashMap::new, Collectors.toList()));
        var stickyCounts = new HashMap<UUID, Integer>();
        if (!query.daily() && !boards.isEmpty()) {
            var versions = boards.values().stream()
                    .map(board -> board.getFirst().latestVersion())
                    .toList();
            try (var selected =
                    captures.selections(query.workspaceId(), query.accountId(), versions, indexer.normalizer())) {
                selected.forEach(doc -> indexer.board(doc.getContent())
                        .ifPresent(board -> stickyCounts.put(
                                doc.getVersion(),
                                Math.toIntExact(board.elements().stream()
                                        .filter(node ->
                                                node instanceof SnapshotBoard.Note note && "sticky".equals(note.kind()))
                                        .count()))));
            }
        }
        return boards.values().stream()
                .map(versions -> {
                    var row = versions.getFirst();
                    var item = new ItemRef(
                            query.workspaceId(), row.itemId(), CapturedBoardDescriptor.BOARD, row.boardId(), null);
                    var events = versions.stream()
                            .map(v -> submitted(v.capturedAt(), actor.get()))
                            .toList();
                    var days = new HashMap<Day, Integer>();
                    if (query.daily()) {
                        for (int i = 0; i < events.size(); i++)
                            days.put(Day.of(events.get(i)), versions.get(i).dayCount());
                    }
                    // A deletion can be followed by a new submission before the directory checks this batch.
                    return new Entry(
                            item,
                            null,
                            events,
                            Map.of(SUBMITTED, row.total()),
                            row.latestVersion().toString(),
                            Map.copyOf(days),
                            query.daily() ? null : new Facts(null, null, null, stickyCounts.get(row.latestVersion())));
                })
                .toList();
    }

    @Override
    public boolean covers(IntegrationKind tool) {
        return IntegrationKind.FIGMA.equals(tool);
    }

    /** A submission is deleted when its time to be kept ends. */
    @Override
    public History historySince(long workspaceId, long accountId, Instant from) {
        var kept = clock.instant().minus(SubmittedDocuments.CAPTURE_RETENTION_DAYS, ChronoUnit.DAYS);
        return from.isBefore(kept) ? History.PARTIAL : History.COMPLETE;
    }

    /** A board shows a member only what they sent themselves, so nobody else acts in the answer. */
    @Override
    public Found activity(long workspaceId, long accountId, Instant from, Instant to) {
        var sender = sender(workspaceId, accountId);
        if (sender.isEmpty()) return Found.NOTHING;
        var person = new PlaceReader.Person(
                PlaceReader.key(IntegrationKind.FIGMA, "account", sender.get().id()), sender.get(), false, accountId);
        var window = new CapturedWorkRepository.Window(from, to, to, Long.MAX_VALUE, Integer.MAX_VALUE, true);
        return new Found(
                captures.activity(workspaceId, accountId, CAPTURED_BOARD, window).stream()
                        .map(row -> new Event(
                                new ItemRef(
                                        workspaceId, row.itemId(), CapturedBoardDescriptor.BOARD, row.boardId(), null),
                                ORIGIN,
                                person,
                                SUBMITTED,
                                row.capturedAt()))
                        .toList(),
                Set.of());
    }

    @Override
    public Optional<Detail> detail(
            ItemRef item, long accountId, ProviderReference.Visible reference, @Nullable String revision) {
        var boardId = item.sourceId();
        if (boardId == null
                || revision == null
                || !item.kind().isCapturedWork()
                || item.connectionId() != null
                || item.parentId() != null
                || !reference.availability().equals("AVAILABLE")
                || !reference.origin().equals(ORIGIN)
                || !reference.kind().equals(CAPTURED_BOARD)
                || !reference.id().equals(Long.toString(item.itemId()))) return Optional.empty();
        var actor = sender(item.workspaceId(), accountId);
        if (actor.isEmpty()) return Optional.empty();
        var history = captures.history(item.workspaceId(), accountId, CAPTURED_BOARD, item.itemId(), boardId);
        var selected = history.stream()
                .filter(row -> row.version().toString().equals(revision))
                .findFirst();
        if (selected.isEmpty()) return Optional.empty();
        return captures.findDocument(
                        item.workspaceId(), accountId, selected.get().version())
                .filter(doc -> indexer.normalizer().equals(doc.getNormalizerId() + "/" + doc.getNormalizerVersion()))
                .map(doc -> indexer.sections(doc.getContent()))
                .map(sections -> {
                    var detail = new FigJamDetailDTO(actor.get(), selected.get().capturedAt(), sections);
                    var events = history.stream()
                            .map(row -> submitted(row.capturedAt(), actor.get()))
                            .toList();
                    return new Detail(events, false, null, null, detail);
                });
    }

    private static SourceOccurrenceDTO submitted(Instant at, ProviderReference.Visible sender) {
        return new SourceOccurrenceDTO(SUBMITTED, at, sender, null);
    }
}
