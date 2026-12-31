package de.tum.cit.aet.hephaestus.work.integrations.outline.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.TimeIdCursor;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkCountDTO;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkCountDTO.WorkCountBeforeDTO;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository.Occurrence;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineWorkRepository.OpenComment;
import de.tum.cit.aet.hephaestus.work.integrations.outline.item.OutlineInsightsDTO.OutlineCollectionDTO;
import de.tum.cit.aet.hephaestus.work.integrations.outline.item.OutlineInsightsDTO.OutlineDayDTO;
import de.tum.cit.aet.hephaestus.work.integrations.outline.item.OutlineInsightsDTO.OutlineDocumentRowDTO;
import de.tum.cit.aet.hephaestus.work.integrations.outline.item.OutlineShelves.Shelf;
import de.tum.cit.aet.hephaestus.work.integrations.outline.item.OutlineShelves.Shelved;
import de.tum.cit.aet.hephaestus.work.people.PeopleService;
import de.tum.cit.aet.hephaestus.work.people.PersonDTO.PersonAccountDTO;
import de.tum.cit.aet.hephaestus.work.people.PersonKeys;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.AbstractMap.SimpleEntry;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriUtils;

/** The documents of the workspace in numbers and rows: where they are, what changed, what is discussed and what went quiet. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class OutlineInsights {
    private static final int QUIET_DAYS = 90;
    private static final Comparator<Shelved> NEWEST_FIRST = Comparator.comparing(Shelved::updated)
            .thenComparingLong(document -> document.item().itemId())
            .reversed();

    private final Optional<OutlineShelves> shelves;
    private final Optional<OutlineReferences> references;
    private final PeopleService people;
    private final Clock clock;

    /**
     * Which documents. An absent part narrows nothing, and several collections or people widen the answer.
     *
     * @param collection ids of collections
     * @param person who published it or saved a revision in the range: keys of people, or {@code me}
     * @param from the first UTC day with a publication or a saved revision that the reader may see
     * @param to the UTC day after the last one
     * @param quietSince documents without an edit since the start of this UTC day
     * @param unresolved whether it has an unresolved comment
     * @param q words in the title
     */
    public record Filter(
            @Nullable List<String> collection,
            @Nullable List<String> person,

            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable
            LocalDate from,

            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable
            LocalDate to,

            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) @Nullable
            LocalDate quietSince,

            @Nullable Boolean unresolved,
            @Nullable String q) {
        private static final Set<String> SEVERAL = Set.of("collection", "person");
        private static final Set<String> ONE = Set.of("from", "to", "quietSince", "unresolved", "q");

        /**
         * Refuses what the fields cannot tell from an absent filter, because such a list would be wider than its number.
         *
         * @param beside the keys of the request that are not part of the question, such as the cursor
         */
        static void check(Map<String, List<String>> parameters, Set<String> beside) {
            parameters.forEach((key, given) -> {
                if (!SEVERAL.contains(key) && !ONE.contains(key) && !beside.contains(key))
                    throw new InvalidInputException("Documents have no such filter. Check the address.");
                if (given.isEmpty()
                        || given.stream().anyMatch(String::isBlank)
                        || (given.size() > 1 && !SEVERAL.contains(key)))
                    throw new InvalidInputException(
                            "Give " + key + (SEVERAL.contains(key) ? " a value." : " one value."));
            });
        }

        /** The text that asks for the same documents, with other parts in place of these. Its keys are sorted. */
        private String query(Map<String, ?> instead) {
            var parts = new TreeMap<String, Object>();
            Stream.of(
                            new SimpleEntry<>("collection", collection),
                            new SimpleEntry<>("from", from),
                            new SimpleEntry<>("person", person),
                            new SimpleEntry<>("q", q),
                            new SimpleEntry<>("quietSince", quietSince),
                            new SimpleEntry<>("to", to),
                            new SimpleEntry<>("unresolved", unresolved))
                    .filter(part -> part.getValue() != null)
                    .forEach(part -> parts.put(part.getKey(), part.getValue()));
            parts.putAll(instead);
            return parts.entrySet().stream()
                    .flatMap(part -> (part.getValue() instanceof List<?> several
                                    ? several.stream()
                                            .map(Object::toString)
                                            .sorted()
                                            .distinct()
                                    : Stream.of(part.getValue().toString()))
                            .map(value -> part.getKey() + "=" + UriUtils.encode(value, StandardCharsets.UTF_8)))
                    .collect(Collectors.joining("&"));
        }
    }

    // The documents that match, each with the occurrences that made it match.
    private record Found(
            Shelf shelf, List<Match> matches, @Nullable WorkCountBeforeDTO before) {}

    private record Match(Shelved document, List<Occurrence> rows) {
        long count(String kind) {
            return rows.stream().filter(row -> row.kind().equals(kind)).count();
        }
    }

    public CursorPageDTO<OutlineDocumentRowDTO> documents(
            long workspaceId, long accountId, Filter filter, @Nullable String cursor, int size) {
        if (size < 1 || size > 50) throw new InvalidInputException("Choose a page size from 1 to 50.");
        var after = TimeIdCursor.decode(cursor);
        return answer(workspaceId, accountId, filter, found -> page(workspaceId, accountId, found, after, size))
                .orElseGet(CursorPageDTO::empty);
    }

    private CursorPageDTO<OutlineDocumentRowDTO> page(
            long workspaceId, long accountId, Found found, @Nullable TimeIdCursor after, int size) {
        var rows = found.matches().stream()
                .filter(match -> after == null || isAfter(match.document(), after))
                .sorted(Comparator.comparing(Match::document, NEWEST_FIRST))
                .limit(size + 1L)
                .toList();
        var references = this.references
                .orElseThrow()
                .references(
                        workspaceId,
                        accountId,
                        rows.stream().map(match -> match.document().item()).toList());
        var shown = rows.stream()
                .limit(size)
                .flatMap(match -> references.get(match.document().item().itemId()) instanceof Visible visible
                        ? Stream.of(row(match, visible))
                        : Stream.empty())
                .toList();
        // The document of the cursor was admitted in the same moment as the rows.
        var last = rows.size() <= size ? null : rows.get(size - 1).document();
        return new CursorPageDTO<>(
                shown,
                last == null
                        ? null
                        : new TimeIdCursor(last.updated(), last.item().itemId()).encode());
    }

    /** Every collection with a document that the reader may open, by name. */
    public List<OutlineCollectionRowDTO> collections(long workspaceId, long accountId) {
        return shelves.flatMap(outline -> outline.read(workspaceId, accountId, Function.identity())).stream()
                .flatMap(shelf -> shelf.collections().values().stream())
                .map(OutlineCollectionRowDTO::from)
                .toList();
    }

    public OutlineInsightsDTO summary(long workspaceId, long accountId, Filter filter) {
        var now = clock.instant();
        var today = LocalDate.ofInstant(now, ZoneOffset.UTC);
        var quietSince = Objects.requireNonNullElse(filter.quietSince(), today.minusDays(QUIET_DAYS));
        var found = answer(workspaceId, accountId, filter, Function.identity()).orElse(null);
        var matches = found == null ? List.<Match>of() : found.matches();
        var documents = matches.stream().map(Match::document).toList();
        return new OutlineInsightsDTO(
                new WorkCountDTO(documents.size(), filter.query(Map.of()), found == null ? null : found.before()),
                unresolved(documents, filter, Map.of()),
                quiet(documents, quietSince, filter, Map.of()),
                quietSince,
                now,
                found == null ? List.of() : collections(found.shelf(), documents, quietSince, filter),
                days(matches, filter));
    }

    private static List<OutlineCollectionDTO> collections(
            Shelf shelf, List<Shelved> documents, LocalDate quietSince, Filter filter) {
        var inside = documents.stream().collect(Collectors.groupingBy(Shelved::collection));
        return shelf.collections().entrySet().stream()
                .filter(collection -> inside.containsKey(collection.getKey()))
                .map(collection -> {
                    var there = inside.getOrDefault(collection.getKey(), List.of());
                    var key = Map.of("collection", collection.getKey());
                    return new OutlineCollectionDTO(
                            collection.getKey(),
                            collection.getValue().reference(),
                            new WorkCountDTO(there.size(), filter.query(key), null),
                            unresolved(there, filter, key),
                            quiet(there, quietSince, filter, key),
                            there.stream()
                                    .map(Shelved::updated)
                                    .max(Comparator.naturalOrder())
                                    .orElseThrow());
                })
                .toList();
    }

    private static List<OutlineDayDTO> days(List<Match> matches, Filter filter) {
        var days = new TreeMap<LocalDate, Integer>();
        for (var match : matches)
            match.rows().stream()
                    .map(row -> LocalDate.ofInstant(row.occurred(), ZoneOffset.UTC))
                    .distinct()
                    .forEach(day -> days.merge(day, 1, Integer::sum));
        return days.entrySet().stream()
                .map(day -> new OutlineDayDTO(
                        day.getKey(),
                        new WorkCountDTO(
                                day.getValue(),
                                filter.query(Map.of(
                                        "from", day.getKey(), "to", day.getKey().plusDays(1))),
                                null)))
                .toList();
    }

    /** What {@code answer} makes of the matching documents, in the one snapshot that also admitted them. */
    private <T> Optional<T> answer(long workspaceId, long accountId, Filter filter, Function<Found, T> answer) {
        var from = filter.from();
        var to = filter.to();
        if (Stream.of(Optional.ofNullable(from), Optional.ofNullable(to), Optional.ofNullable(filter.quietSince()))
                .flatMap(Optional::stream)
                .anyMatch(day -> !isAccepted(day)))
            throw new InvalidInputException("Choose a day from 1970 on, such as 2026-12-28.");
        if (from != null && to != null && !from.isBefore(to))
            throw new InvalidInputException("Choose an end that is after the start.");
        var person = filter.person();
        var subjects = person == null ? null : subjects(workspaceId, accountId, person);
        var collections = Objects.requireNonNullElse(filter.collection(), List.<String>of());
        var result = shelves.flatMap(outline -> outline.read(workspaceId, accountId, shelf -> {
            requireAll(collections, shelf.collections().keySet());
            WorkCountBeforeDTO before = null;
            if (from != null && to != null) {
                var earlier = from.minusDays(ChronoUnit.DAYS.between(from, to));
                // Its filter must list the documents, and a list refuses such a day.
                if (isAccepted(earlier))
                    before = new WorkCountBeforeDTO(
                            matches(shelf, filter, subjects, earlier, from).size(),
                            filter.query(Map.of("from", earlier, "to", from)));
            }
            return answer.apply(new Found(shelf, matches(shelf, filter, subjects, from, to), before));
        }));
        if (result.isEmpty()) requireAll(collections, Set.of());
        return result;
    }

    private static void requireAll(List<String> asked, Set<String> readable) {
        for (var id : asked) if (!readable.contains(id)) throw new EntityNotFoundException("Collection", id);
    }

    private static List<Match> matches(
            Shelf shelf,
            Filter filter,
            @Nullable Set<Subject> subjects,
            @Nullable LocalDate from,
            @Nullable LocalDate to) {
        var collection = filter.collection();
        var quietSince = filter.quietSince();
        var words = filter.q() == null ? "" : filter.q().strip().toLowerCase(Locale.ROOT);
        return shelf.documents().stream()
                .filter(document -> collection == null || collection.contains(document.collection()))
                .filter(document -> filter.unresolved() == null
                        || filter.unresolved() == !document.open().isEmpty())
                .filter(document -> quietSince == null || document.updated().isBefore(start(quietSince)))
                .filter(document -> words.isEmpty()
                        || Objects.requireNonNullElse(document.title(), "")
                                .toLowerCase(Locale.ROOT)
                                .contains(words))
                .map(document -> new Match(
                        document,
                        document.rows().stream()
                                .filter(row -> from == null || !row.occurred().isBefore(start(from)))
                                .filter(row -> to == null || row.occurred().isBefore(start(to)))
                                .filter(row -> subjects == null
                                        || subjects.contains(
                                                new Subject(document.origin().sourceKey(), by(row))))
                                .toList()))
                .filter(match -> !match.rows().isEmpty())
                .toList();
    }

    private static boolean isAccepted(LocalDate day) {
        return day.getYear() >= 1970 && day.getYear() <= 9999;
    }

    private static Instant start(LocalDate day) {
        return day.atStartOfDay(ZoneOffset.UTC).toInstant();
    }

    // Two servers can give the same id to two people.
    private record Subject(String connection, String id) {}

    // A person that the reader may not see answers like one that is not there.
    private Set<Subject> subjects(long workspaceId, long accountId, List<String> persons) {
        // Only members reach this read, and it shows an admin no more than any other member.
        var reader = new PeopleService.Reader(accountId, true, false);
        var own = PersonKeys.ofMember(accountId);
        return persons.stream()
                .map(key -> key.equals("me") || key.equals(own)
                        ? people.me(workspaceId, reader)
                        : people.one(workspaceId, reader, key))
                .flatMap(person -> person.accounts().stream())
                .map(PersonAccountDTO::reference)
                .filter(account ->
                        IntegrationKind.OUTLINE.name().equals(account.origin().provider()))
                .map(account -> new Subject(account.origin().sourceKey(), account.id()))
                .collect(Collectors.toSet());
    }

    // A publication belongs to the author of the document. Outline does not say who published it.
    private static String by(Occurrence row) {
        return Objects.requireNonNullElse(row.actor() == null ? row.creator() : row.actor(), "");
    }

    private static boolean isAfter(Shelved document, TimeIdCursor cursor) {
        int time = document.updated().compareTo(cursor.at());
        return time < 0 || (time == 0 && document.item().itemId() < cursor.id());
    }

    // Null if the filter leaves such documents out: a zero would then say that there are none.
    private static @Nullable WorkCountDTO unresolved(List<Shelved> documents, Filter filter, Map<String, ?> narrowed) {
        if (Boolean.FALSE.equals(filter.unresolved())) return null;
        var parts = new HashMap<String, Object>(narrowed);
        parts.put("unresolved", true);
        return new WorkCountDTO(
                (int) documents.stream()
                        .filter(document -> !document.open().isEmpty())
                        .count(),
                filter.query(parts),
                null);
    }

    private static WorkCountDTO quiet(
            List<Shelved> documents, LocalDate since, Filter filter, Map<String, ?> narrowed) {
        var parts = new HashMap<String, Object>(narrowed);
        parts.put("quietSince", since);
        return new WorkCountDTO(
                (int) documents.stream()
                        .filter(document -> document.updated().isBefore(start(since)))
                        .count(),
                filter.query(parts),
                null);
    }

    private static OutlineDocumentRowDTO row(Match match, Visible reference) {
        var document = match.document();
        var origin = document.origin();
        var newest = document.rows().getFirst();
        var first = document.rows().getLast();
        var editor = newest.actor();
        return new OutlineDocumentRowDTO(
                Long.toString(document.item().itemId()),
                reference,
                document.collection(),
                document.parent(),
                person(origin, first.creator(), first.creatorName()),
                first.published(),
                document.updated(),
                editor == null || !newest.occurred().equals(document.updated())
                        ? null
                        : person(origin, editor, newest.actorName()),
                (int) match.count("REVISED"),
                document.open().size(),
                document.open().stream()
                        .map(OpenComment::created)
                        .min(Comparator.naturalOrder())
                        .orElse(null));
    }

    private static @Nullable Visible person(
            ProviderReference.Origin origin, @Nullable String subject, @Nullable String name) {
        return subject == null || subject.isBlank() ? null : origin.person(subject, null, name, null);
    }
}
