package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningEntries.Entry;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.TimeUuidCursor;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.QuestionRepository.Answer;
import de.tum.cit.aet.hephaestus.reviews.checks.QuestionRepository.Finding;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewQuestionsDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewQuestionsDTO.OpenFindingDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewQuestionsDTO.QuestionCheckDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewQuestionsDTO.QuestionCountsDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewQuestionsDTO.ReviewQuestionDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewQuestionsDTO.ReviewedEntryDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Scope;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Summary;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Question;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.function.ToLongFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/**
 * What the reviews answered over several pieces of work. The reader sees the answers about their own work, and about
 * all other work that they can open in its tool. It asks the tools, so it holds no transaction.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class QuestionService {
    private final CheckSummaries summaries;
    private final QuestionRepository rows;
    private final CheckReaders readers;
    private final QuotesInText quotes;
    private final LearningEntries learning;
    private final ProductReferenceQuery references;
    private final Clock clock;

    /** @param days how far the counts look back */
    record Asked(long workspace, long reader, Scope scope, int days) {}

    ReviewQuestionsDTO questions(Asked asked) {
        var since = since(asked);
        var answered = summaries.read(asked.workspace(), asked.reader(), asked.scope(), since);
        return readers.withQuotes(asked.workspace(), asked.reader(), access -> {
            var findings = rows
                    .findings(asked.workspace(), asked.reader(), asked.scope(), null, since, null, Integer.MAX_VALUE)
                    .stream()
                    .filter(shown(asked.scope(), access, Finding::item))
                    .toList();
            var named = Stream.concat(
                            answered.stream().map(Summary::question).flatMap(QuestionService::entries),
                            findings.stream().flatMap(finding -> finding.entries().stream()))
                    .collect(Collectors.toSet());
            var learned = learned(asked.workspace(), named);
            return new ReviewQuestionsDTO(
                    learned.entries().values().stream()
                            .map(entry -> entry(entry, learned, findings))
                            .toList(),
                    answered.stream().map(summary -> question(summary, learned)).toList(),
                    Math.toIntExact(findings.stream()
                            .filter(finding -> finding.entries().isEmpty())
                            .count()));
        });
    }

    CursorPageDTO<QuestionCheckDTO> checks(Asked asked, long criterion, @Nullable String cursor, int size) {
        var after = TimeUuidCursor.decode(cursor);
        return page(
                asked,
                size,
                () -> rows.answers(
                        asked.workspace(), asked.reader(), asked.scope(), criterion, since(asked), after, size + 1),
                Answer::item,
                answer -> new TimeUuidCursor(answer.occurredAt(), answer.check()),
                (_, _) -> QuestionService::check);
    }

    CursorPageDTO<QuestionCheckDTO> itemChecks(
            long workspace, long reader, long item, boolean currentOnly, @Nullable String cursor, int size) {
        var after = TimeUuidCursor.decode(cursor);
        return readers.withQuotes(workspace, reader, access -> {
            if (!access.mayOpen(item)) return new CursorPageDTO<>(List.of(), null);
            var visible = rows.reviewChildren(workspace, item).stream()
                    .filter(access::mayOpen)
                    .collect(Collectors.toSet());
            visible.add(item);
            var found = rows.onItem(workspace, reader, visible, currentOnly, after, size + 1);
            var page = found.stream().limit(size).toList();
            var last = found.size() > size ? page.getLast() : null;
            var work =
                    references.items(workspace, page.stream().map(Answer::item).collect(Collectors.toSet()));
            return new CursorPageDTO<>(
                    page.stream()
                            .filter(row -> work.containsKey(row.item()))
                            .map(row -> check(row, Objects.requireNonNull(work.get(row.item()))))
                            .toList(),
                    last == null ? null : new TimeUuidCursor(last.reviewedAt(), last.check()).encode());
        });
    }

    /** @param entry only what counts for this entry, or null for everything */
    CursorPageDTO<OpenFindingDTO> findings(Asked asked, @Nullable String entry, @Nullable String cursor, int size) {
        var after = TimeUuidCursor.decode(cursor);
        return page(
                asked,
                size,
                () -> rows.findings(
                        asked.workspace(),
                        asked.reader(),
                        asked.scope(),
                        entry == null ? null : countingFor(asked.workspace(), entry),
                        since(asked),
                        after,
                        size + 1),
                Finding::item,
                finding -> new TimeUuidCursor(finding.recordedAt(), finding.id()),
                (findings, access) -> {
                    var visible = quotes.ofEach(
                            asked.workspace(),
                            findings.stream().map(Finding::version).toList(),
                            access);
                    var learned = learned(
                            asked.workspace(),
                            findings.stream()
                                    .flatMap(finding -> finding.entries().stream())
                                    .collect(Collectors.toSet()));
                    return (finding, work) -> finding(
                            finding,
                            Objects.requireNonNull(visible.get(finding.version()))
                                    .shown(finding.statement()),
                            learned.keys(finding.entries()),
                            work);
                });
    }

    /**
     * One page. Work that the reader cannot open is left out after the read, so a page can be shorter than its size and
     * still have a next one.
     *
     * @param write gets the rows that the reader sees, and answers how each of them is written
     */
    private <R, D> CursorPageDTO<D> page(
            Asked asked,
            int size,
            Supplier<List<R>> read,
            ToLongFunction<R> item,
            Function<R, TimeUuidCursor> position,
            BiFunction<List<R>, QuoteAccess, BiFunction<R, ItemRefDTO, D>> write) {
        return readers.withQuotes(asked.workspace(), asked.reader(), access -> {
            var found = read.get();
            var page = found.stream().limit(size).toList();
            var shown = page.stream().filter(shown(asked.scope(), access, item)).toList();
            var work = references.items(
                    asked.workspace(), shown.stream().map(item::applyAsLong).collect(Collectors.toSet()));
            var written = write.apply(shown, access);
            return new CursorPageDTO<>(
                    shown.stream()
                            .filter(row -> work.containsKey(item.applyAsLong(row)))
                            .map(row -> written.apply(row, Objects.requireNonNull(work.get(item.applyAsLong(row)))))
                            .toList(),
                    found.size() > size ? position.apply(page.getLast()).encode() : null);
        });
    }

    /** What is about the reader is for them, also when they cannot open the work any more. */
    private static <R> Predicate<R> shown(Scope scope, QuoteAccess access, ToLongFunction<R> item) {
        return row -> scope.mine() || access.mayOpen(item.applyAsLong(row));
    }

    private Instant since(Asked asked) {
        return clock.instant().minus(Duration.ofDays(asked.days()));
    }

    private static Stream<Long> entries(Question question) {
        return Stream.concat(question.basedOn().stream(), question.relevantTo().stream());
    }

    /** These entries and the outcomes that evidence about them counts for, in the order of Learning. */
    private Learned learned(long workspace, Set<Long> named) {
        if (named.isEmpty()) return new Learned(Map.of(), Map.of());
        var outcomes = learning.outcomes(workspace, named);
        var wanted = Stream.concat(named.stream(), outcomes.values().stream().flatMap(Set::stream))
                .collect(Collectors.toSet());
        // An archived entry keeps its name and comes last.
        var entries = Stream.concat(
                        learning.inUse(workspace).stream().filter(entry -> wanted.contains(entry.id())),
                        learning.withIds(workspace, wanted).stream())
                .collect(Collectors.toMap(Entry::id, Function.identity(), (first, _) -> first, LinkedHashMap::new));
        return new Learned(entries, outcomes);
    }

    private Set<Long> countingFor(long workspace, String key) {
        long wanted = learning.withKeys(workspace, List.of(key)).stream()
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Learning entry", key))
                .id();
        return Stream.concat(
                        Stream.of(wanted),
                        learning.outcomes(workspace, rows.entries(workspace)).entrySet().stream()
                                .filter(named -> named.getValue().contains(wanted))
                                .map(Map.Entry::getKey))
                .collect(Collectors.toSet());
    }

    /** @param outcomes what evidence counts for, by the entry that a question or a finding names */
    private record Learned(Map<Long, Entry> entries, Map<Long, Set<Long>> outcomes) {
        List<String> keys(Collection<Long> ids) {
            return ids.stream()
                    .map(entries::get)
                    .filter(Objects::nonNull)
                    .map(Entry::key)
                    .toList();
        }

        Set<Long> outcomesOf(Stream<Long> named) {
            return named.flatMap(id -> outcomes.getOrDefault(id, Set.of()).stream())
                    .collect(Collectors.toCollection(TreeSet::new));
        }

        boolean countsFor(Collection<Long> named, long entry) {
            return named.contains(entry) || outcomesOf(named.stream()).contains(entry);
        }
    }

    private static ReviewedEntryDTO entry(Entry entry, Learned learned, List<Finding> findings) {
        return new ReviewedEntryDTO(
                entry.key(),
                entry.type(),
                entry.name(),
                entry.icon(),
                entry.color(),
                Math.toIntExact(findings.stream()
                        .filter(finding -> learned.countsFor(finding.entries(), entry.id()))
                        .count()));
    }

    private static ReviewQuestionDTO question(Summary summary, Learned learned) {
        var question = summary.question();
        return new ReviewQuestionDTO(
                question.criterion(),
                question.words(),
                question.asked(),
                learned.keys(question.basedOn()),
                learned.keys(question.relevantTo()),
                learned.keys(learned.outcomesOf(entries(question))),
                new QuestionCountsDTO(
                        summary.met(),
                        summary.partlyMet(),
                        summary.notMet(),
                        summary.inconclusive(),
                        summary.notApplicable(),
                        summary.notChecked()),
                summary.status(),
                summary.change());
    }

    private static QuestionCheckDTO check(Answer answer, ItemRefDTO work) {
        return new QuestionCheckDTO(
                answer.check(),
                answer.review(),
                answer.reviewedAt(),
                work,
                answer.partType(),
                answer.partKey(),
                answer.question(),
                answer.status(),
                answer.inconclusive(),
                answer.label(),
                answer.interpretation(),
                answer.value(),
                answer.total(),
                answer.unit(),
                answer.occurredAt(),
                answer.end());
    }

    private static OpenFindingDTO finding(Finding finding, String statement, List<String> entries, ItemRefDTO work) {
        return new OpenFindingDTO(
                finding.id(),
                finding.version(),
                finding.review(),
                work,
                finding.kind(),
                statement,
                finding.severity(),
                entries,
                finding.explainsCheck(),
                finding.recordedAt());
    }
}
