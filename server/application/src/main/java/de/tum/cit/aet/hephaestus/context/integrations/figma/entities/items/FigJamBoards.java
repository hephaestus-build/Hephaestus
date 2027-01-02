package de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader.plain;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.SnapshotBoard;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.SubmittedBoards;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.SubmittedBoards.Submission;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigJamBoardDTO.FigJamLeftOutDTO;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigJamBoardDTO.FigJamSubmissionDTO;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigJamInsightsDTO.FigJamBoardRowDTO;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.FigJamInsightsDTO.FigJamDayDTO;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.adapter.FigmaSelectionIndexer;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.adapter.SubmittedBoard;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.adapter.SubmittedBoard.Look;
import de.tum.cit.aet.hephaestus.context.integrations.figma.entities.items.dto.FigJamNodeDTO;
import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkService;
import de.tum.cit.aet.hephaestus.context.queries.AdmittedWorkService.Opening;
import de.tum.cit.aet.hephaestus.context.queries.WorkCountDTO;
import de.tum.cit.aet.hephaestus.context.queries.WorkCountDTO.WorkCountBeforeDTO;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.TimeIdCursor;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriUtils;

/** The boards that the reader submitted. No read says that another member submitted the same board. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class FigJamBoards {
    private final SubmittedBoards submitted;
    private final AdmittedWorkService work;
    private final Clock clock;

    /**
     * Which boards. An absent part narrows nothing.
     *
     * @param from the first UTC day with a submission
     * @param to the UTC day after the last one
     * @param q words in the title of the newest submission
     */
    public record Filter(
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable
            LocalDate from,

            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable
            LocalDate to,

            @Nullable String q) {
        private static final Set<String> KEYS = Set.of("from", "to", "q");

        /**
         * Refuses what the fields cannot tell from an absent filter, because such a list would be wider than its number.
         *
         * @param beside the keys of the request that are not part of the question, such as the cursor
         */
        static void check(Map<String, List<String>> parameters, Set<String> beside) {
            parameters.forEach((key, given) -> {
                if (!KEYS.contains(key) && !beside.contains(key))
                    throw new InvalidInputException("Boards have no such filter. Check the address.");
                if (given.size() != 1 || given.getFirst().isBlank())
                    throw new InvalidInputException("Give " + key + " one value.");
            });
        }

        private void checkDays() {
            if (Stream.of(Optional.ofNullable(from), Optional.ofNullable(to))
                    .flatMap(Optional::stream)
                    .anyMatch(day -> !isAccepted(day)))
                throw new InvalidInputException("Choose a day from 1970 on, such as 2026-12-28.");
            if (from != null && to != null && !from.isBefore(to))
                throw new InvalidInputException("Choose an end that is after the start.");
        }

        /** The same boards in another period. */
        private Filter in(LocalDate start, LocalDate end) {
            return new Filter(start, end, q);
        }

        /** The text that asks for these boards. Its keys are sorted. */
        private String query() {
            var parts = new TreeMap<String, String>();
            if (from != null) parts.put("from", from.toString());
            if (q != null) parts.put("q", UriUtils.encode(q, StandardCharsets.UTF_8));
            if (to != null) parts.put("to", to.toString());
            return parts.entrySet().stream()
                    .map(part -> part.getKey() + "=" + part.getValue())
                    .collect(Collectors.joining("&"));
        }
    }

    /** A board that matches, with the submissions that made it match. */
    private record Match(Submission newest, List<Submission> submissions) {}

    public CursorPageDTO<FigJamBoardRowDTO> list(
            PersonAct act, long workspaceId, Filter filter, @Nullable String cursor, int size) {
        if (size < 1 || size > 50) throw new InvalidInputException("Choose a page size from 1 to 50.");
        filter.checkDays();
        var after = TimeIdCursor.decode(cursor);
        var rows = matches(submitted.all(act, workspaceId), filter).stream()
                .filter(match -> after == null || isAfter(match.newest(), after))
                .limit(size + 1L)
                .toList();
        var page = rows.subList(0, Math.min(size, rows.size()));
        var sizes = sizes(act, workspaceId, page);
        var shown = work.shown(
                workspaceId,
                act,
                page.stream().map(match -> match.newest().itemId()).toList());
        var last = rows.size() <= size ? null : page.getLast().newest();
        return new CursorPageDTO<>(
                page.stream()
                        .flatMap(match -> {
                            var newest = match.newest();
                            var item = shown.get(newest.itemId());
                            if (item == null) return Stream.empty();
                            var held = sizes.get(newest.version());
                            return Stream.of(new FigJamBoardRowDTO(
                                    item.id(),
                                    item.reference(),
                                    newest.submittedAt(),
                                    newest.expiresAt(),
                                    newest.extent(),
                                    match.submissions().size(),
                                    held == null ? null : held.sections(),
                                    held == null ? null : held.stickies()));
                        })
                        .toList(),
                last == null ? null : new TimeIdCursor(last.submittedAt(), last.itemId()).encode());
    }

    public FigJamInsightsDTO insights(PersonAct act, long workspaceId, Filter filter) {
        filter.checkDays();
        var all = submitted.all(act, workspaceId);
        var matches = matches(all, filter);
        var sizes = sizes(act, workspaceId, matches);
        return new FigJamInsightsDTO(
                new WorkCountDTO(matches.size(), filter.query(), before(all, filter)),
                matches.stream().mapToInt(match -> match.submissions().size()).sum(),
                sizes.values().stream().mapToInt(SubmittedBoard.Size::stickies).sum(),
                clock.instant(),
                days(matches, filter));
    }

    private Map<UUID, SubmittedBoard.Size> sizes(PersonAct act, long workspaceId, List<Match> boards) {
        return submitted.read(
                act,
                workspaceId,
                boards.stream().map(match -> match.newest().version()).toList(),
                FigmaSelectionIndexer.NORMALIZER,
                SubmittedBoard::size);
    }

    /** The newest submission of an opened board. */
    public Optional<FigJamBoardDTO> board(PersonAct act, Opening root) {
        long workspaceId = root.item().workspaceId();
        var history = submitted.all(act, workspaceId).stream()
                .filter(row -> row.itemId() == root.item().itemId())
                .toList();
        // A submission that arrived after the board was opened belongs to the next read.
        var shown = history.stream()
                .filter(row -> row.version().toString().equals(root.revision()))
                .findFirst();
        if (shown.isEmpty()) return Optional.empty();
        var layout = submitted
                .read(
                        act,
                        workspaceId,
                        List.of(shown.get().version()),
                        FigmaSelectionIndexer.NORMALIZER,
                        SubmittedBoard::layout)
                .get(shown.get().version());
        if (layout == null) return Optional.empty();
        return Optional.of(new FigJamBoardDTO(
                shown.get().submittedAt(),
                shown.get().expiresAt(),
                shown.get().extent(),
                history.stream()
                        .map(row -> new FigJamSubmissionDTO(row.version().toString(), row.submittedAt()))
                        .toList(),
                nodes(layout),
                layout.board().limitations().stream()
                        .map(left -> new FigJamLeftOutDTO(left.code(), left.count()))
                        .toList()));
    }

    private static List<FigJamNodeDTO> nodes(SubmittedBoard.Layout layout) {
        var cells = layout.board().elements().stream()
                .filter(SnapshotBoard.Cell.class::isInstance)
                .map(SnapshotBoard.Cell.class::cast)
                .collect(Collectors.groupingBy(
                        SnapshotBoard.Cell::parent,
                        Collectors.mapping(
                                cell -> new FigJamNodeDTO.Cell(
                                        cell.id(), cell.row(), cell.column(), plain(cell.text())),
                                Collectors.toList())));
        return layout.board().elements().stream()
                .flatMap(node -> {
                    var look = Objects.requireNonNull(layout.looks().get(node.id()));
                    return node(node, look, cells.getOrDefault(node.id(), List.of()));
                })
                .toList();
    }

    private static Stream<FigJamNodeDTO> node(SnapshotBoard.Node node, Look look, List<FigJamNodeDTO.Cell> cells) {
        return switch (node) {
            case SnapshotBoard.Section section ->
                Stream.of(new FigJamNodeDTO.Section(
                        "SECTION", section.id(), section.parent(), plain(section.name()), look.bounds()));
            case SnapshotBoard.Note note ->
                Stream.of(new FigJamNodeDTO.Note(
                        "NOTE",
                        note.id(),
                        note.parent(),
                        note.kind(),
                        plain(note.text()),
                        look.color(),
                        look.author(),
                        note.cell(),
                        look.bounds()));
            case SnapshotBoard.Table table ->
                Stream.of(new FigJamNodeDTO.Table(
                        "TABLE",
                        table.id(),
                        table.parent(),
                        table.rows(),
                        table.columns(),
                        table.headerRow(),
                        table.headerColumn(),
                        cells));
            case SnapshotBoard.Connector connector ->
                Stream.of(new FigJamNodeDTO.Connector(
                        "CONNECTOR",
                        connector.id(),
                        connector.parent(),
                        plain(connector.text()),
                        end(connector.from()),
                        end(connector.to())));
            // Its table carries it.
            case SnapshotBoard.Cell ignored -> Stream.empty();
        };
    }

    private static FigJamNodeDTO.End end(SnapshotBoard.End end) {
        return new FigJamNodeDTO.End(end.kind(), end.element());
    }

    /** Newest submission first. */
    private static List<Match> matches(List<Submission> all, Filter filter) {
        var words = filter.q() == null ? "" : filter.q().strip().toLowerCase(Locale.ROOT);
        return all.stream().collect(Collectors.groupingBy(Submission::itemId)).values().stream()
                .map(board -> new Match(
                        board.getFirst(),
                        board.stream()
                                .filter(row -> filter.from() == null
                                        || !row.submittedAt().isBefore(start(filter.from())))
                                .filter(row ->
                                        filter.to() == null || row.submittedAt().isBefore(start(filter.to())))
                                .toList()))
                .filter(match -> !match.submissions().isEmpty())
                .filter(match -> Objects.requireNonNullElse(match.newest().title(), "")
                        .toLowerCase(Locale.ROOT)
                        .contains(words))
                .sorted(Comparator.comparing((Match match) -> match.newest().submittedAt())
                        .thenComparingLong(match -> match.newest().itemId())
                        .reversed())
                .toList();
    }

    private static @Nullable WorkCountBeforeDTO before(List<Submission> all, Filter filter) {
        var from = filter.from();
        var to = filter.to();
        if (from == null || to == null) return null;
        var earlier = from.minusDays(ChronoUnit.DAYS.between(from, to));
        // Its query must list the boards, and a list refuses such a day.
        if (!isAccepted(earlier)) return null;
        var asked = filter.in(earlier, from);
        return new WorkCountBeforeDTO(matches(all, asked).size(), asked.query());
    }

    private static List<FigJamDayDTO> days(List<Match> matches, Filter filter) {
        var days = matches.stream()
                .flatMap(match -> match.submissions().stream())
                .collect(Collectors.groupingBy(
                        row -> LocalDate.ofInstant(row.submittedAt(), ZoneOffset.UTC),
                        TreeMap::new,
                        Collectors.toList()));
        return days.entrySet().stream()
                .map(day -> new FigJamDayDTO(
                        day.getKey(),
                        new WorkCountDTO(
                                (int) day.getValue().stream()
                                        .map(Submission::itemId)
                                        .distinct()
                                        .count(),
                                filter.in(day.getKey(), day.getKey().plusDays(1))
                                        .query(),
                                null),
                        day.getValue().size()))
                .toList();
    }

    private static boolean isAfter(Submission newest, TimeIdCursor cursor) {
        int time = newest.submittedAt().compareTo(cursor.at());
        return time < 0 || (time == 0 && newest.itemId() < cursor.id());
    }

    private static boolean isAccepted(LocalDate day) {
        return day.getYear() >= 1970 && day.getYear() <= 9999;
    }

    private static Instant start(LocalDate day) {
        return day.atStartOfDay(ZoneOffset.UTC).toInstant();
    }
}
