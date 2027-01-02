package de.tum.cit.aet.hephaestus.reviews.disputes;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckReaders;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionAnswersRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.CriterionAnswersRepository.Row;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.QuotesInText;
import de.tum.cit.aet.hephaestus.reviews.checks.QuotesInText.Words;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class CriterionAnswersService implements CriterionAnswers {
    private final CriterionAnswersRepository rows;
    private final CheckReaders readers;
    private final QuotesInText quotes;
    private final DisputeAuthors authors;
    private final Clock clock;

    @Override
    public List<Problem> problems(long workspaceId, long accountId, long criterionId, Instant since) {
        return readers.withQuotes(workspaceId, accountId, access -> {
            var newest = new LinkedHashMap<Long, Row>();
            rows.standing(workspaceId, accountId, List.of(criterionId)).stream()
                    .filter(row -> row.problem() && !row.reviewed().isBefore(since) && access.mayOpen(row.item()))
                    .forEach(row -> newest.putIfAbsent(row.item(), row));
            // Feedback is written and stored from these words, and a statement with a gap is no source for that.
            var findings = conclusions(workspaceId, newest.values());
            var visible = visible(workspaceId, findings, access);
            findings.replaceAll((_, all) -> all.stream()
                    .filter(one -> !words(visible, one).hides(one.statement()))
                    .toList());
            return problems(newest.values(), findings);
        });
    }

    @Override
    @Transactional(readOnly = true)
    public Set<Long> unmet(long workspaceId, long accountId, Instant since) {
        return rows.unmet(workspaceId, accountId, since);
    }

    @Override
    public Map<UUID, Course> courses(long workspaceId, long accountId, Collection<Written> written) {
        if (written.isEmpty()) return Map.of();
        var criteria = written.stream().map(Written::criterionId).collect(Collectors.toSet());
        var checks = written.stream().flatMap(one -> one.checks().stream()).collect(Collectors.toSet());
        return readers.withQuotes(workspaceId, accountId, access -> {
            var sources = rows.written(workspaceId, accountId, criteria, checks).stream()
                    .filter(row -> row.problem() && !row.corrected() && access.mayOpen(row.item()))
                    .collect(Collectors.groupingBy(Row::criterion));
            var work = new HashMap<Long, List<Piece>>();
            rows.standing(workspaceId, accountId, criteria).stream()
                    .collect(Collectors.groupingBy(Row::criterion))
                    .forEach((criterion, standing) -> work.put(criterion, pieces(standing)));
            var changed = rows.changed(
                    workspaceId,
                    sources.values().stream()
                            .flatMap(List::stream)
                            .map(Row::question)
                            .collect(Collectors.toSet()));
            var disputed = rows.disagreements(workspaceId, accountId, checks);
            var findings = conclusions(
                    workspaceId, sources.values().stream().flatMap(List::stream).toList());
            var visible = visible(workspaceId, findings, access);
            findings.replaceAll((_, all) -> all.stream()
                    .map(one -> new Conclusion(
                            one.finding(), one.version(), words(visible, one).shown(one.statement())))
                    .toList());
            return written.stream().collect(Collectors.toMap(Written::id, one -> {
                var own = sources.getOrDefault(one.criterionId(), List.of()).stream()
                        .filter(row -> one.checks().contains(row.check()))
                        .toList();
                var closed = new HashSet<>(one.checks());
                own.forEach(row -> closed.remove(row.check()));
                return new Course(
                        problems(own, findings),
                        closed,
                        clean(work.getOrDefault(one.criterionId(), List.of()), one.at(), access),
                        own.stream()
                                .map(row -> changed.get(row.question()))
                                .filter(Objects::nonNull)
                                .min(Comparator.naturalOrder())
                                .orElse(null),
                        disagreement(own.stream().map(Row::check).toList(), disputed));
            }));
        });
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, Question> questions(long workspaceId, Collection<Long> versions) {
        return rows.questions(workspaceId, versions);
    }

    @Override
    @Transactional(readOnly = true)
    public @Nullable Disagreement disagreement(long workspaceId, long accountId, Set<UUID> problems) {
        return disagreement(problems, rows.disagreements(workspaceId, accountId, problems));
    }

    @Override
    @Transactional
    public void disagree(long workspaceId, long accountId, Set<UUID> checks, @Nullable String reason) {
        var words = reason == null || reason.isBlank() ? null : reason.strip();
        authors.hold(accountId);
        rows.disagree(workspaceId, accountId, checks, words, clock.instant());
    }

    @Override
    @Transactional
    public void agree(long workspaceId, long accountId, Set<UUID> checks) {
        authors.hold(accountId);
        rows.agree(workspaceId, accountId, checks);
    }

    /** One dispute of several problems is none of the whole, because the text still rests on the others. */
    private static @Nullable Disagreement disagreement(Collection<UUID> problems, Map<UUID, Disagreement> disputed) {
        if (problems.isEmpty() || !disputed.keySet().containsAll(problems)) return null;
        var said = problems.stream()
                .map(check -> Objects.requireNonNull(disputed.get(check)))
                .sorted(Comparator.comparing(Disagreement::at).reversed())
                .toList();
        return new Disagreement(
                said.getFirst().at(),
                said.stream()
                        .map(Disagreement::reason)
                        .filter(Objects::nonNull)
                        .findFirst()
                        .orElse(null));
    }

    private Map<UUID, List<Conclusion>> conclusions(long workspace, Collection<Row> found) {
        return found.isEmpty()
                ? new HashMap<>()
                : new HashMap<>(rows.conclusions(
                        workspace, found.stream().map(Row::check).collect(Collectors.toSet())));
    }

    private Map<UUID, Words> visible(long workspace, Map<UUID, List<Conclusion>> findings, QuoteAccess access) {
        var versions = findings.values().stream()
                .flatMap(List::stream)
                .map(Conclusion::version)
                .toList();
        return quotes.ofEach(workspace, versions, access);
    }

    private static Words words(Map<UUID, Words> visible, Conclusion finding) {
        return Objects.requireNonNull(visible.get(finding.version()));
    }

    private static List<Problem> problems(Collection<Row> found, Map<UUID, List<Conclusion>> findings) {
        return found.stream()
                .map(row -> new Problem(
                        row.check(),
                        row.review(),
                        row.item(),
                        row.reviewed(),
                        row.question(),
                        row.words(),
                        Objects.requireNonNull(row.label()),
                        row.origin().equals("BACKFILL"),
                        findings.getOrDefault(row.check(), List.of())))
                .toList();
    }

    /** One piece of work with what its answers say together. */
    private record Piece(Row newest, boolean problem, boolean clean) {}

    /** One for each piece of work, oldest first. All its answers together decide, so one clean file hides no other. */
    private static List<Piece> pieces(List<Row> standing) {
        return standing.stream().collect(Collectors.groupingBy(Row::item)).values().stream()
                .map(answers -> new Piece(
                        answers.stream()
                                .max(Comparator.comparing(Row::at).thenComparing(Row::check))
                                .orElseThrow(),
                        answers.stream().anyMatch(Row::problem),
                        answers.stream().allMatch(row -> "MET".equals(row.interpretation()))))
                .filter(piece -> piece.newest().occasioned())
                .sorted(Comparator.comparing((Piece piece) -> piece.newest().reviewed())
                        .thenComparing(piece -> piece.newest().check()))
                .toList();
    }

    /** A problem starts the count again, until enough pieces came back clean. */
    private static List<Clean> clean(List<Piece> work, Instant after, QuoteAccess access) {
        var clean = new ArrayList<Clean>();
        for (var piece : work) {
            var newest = piece.newest();
            if (!newest.reviewed().isAfter(after)) continue;
            if (piece.problem()) clean.clear();
            else if (piece.clean() && access.mayOpen(newest.item()))
                clean.add(new Clean(newest.check(), newest.review(), newest.item(), newest.reviewed()));
            if (clean.size() == CLEAN_NEEDED) break;
        }
        return clean;
    }
}
