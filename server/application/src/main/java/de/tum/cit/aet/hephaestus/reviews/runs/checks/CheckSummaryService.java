package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static java.util.stream.Collectors.groupingBy;
import static java.util.stream.Collectors.toSet;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Question;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckSummaryRepository.LeftOut;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckSummaryRepository.Piece;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Predicate;
import java.util.stream.Stream;
import liquibase.Scope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class CheckSummaryService implements CheckSummaries {
    private final CheckSummaryRepository rows;
    private final CheckReaders readers;
    private final Clock clock;

    @Override
    public List<Summary> read(long workspaceId, long readerId, Scope scope, Instant since) {
        return readers.withQuotes(workspaceId, readerId, access -> {
            if (scope.mine()) {
                // A count of the reader's own work quotes nothing, so it does not depend on what they can open now.
                var recent = clock.instant().minus(Duration.ofDays(STATUS_DAYS));
                var counted = rows.pieces(workspaceId, readerId, scope, since);
                // An old answer about a piece of work belongs to the counts of a longer time, and never to the status.
                return own(counted, since.equals(recent) ? counted : rows.pieces(workspaceId, readerId, scope, recent));
            }
            return all(
                    rows.pieces(workspaceId, readerId, scope, since).stream()
                            .filter(piece -> access.mayOpen(piece.item()))
                            .toList(),
                    rows.leftOut(workspaceId, scope, since).stream()
                            .filter(left -> access.mayOpen(left.item()))
                            .toList());
        });
    }

    /**
     * Both newest first.
     *
     * @param recent what the answers of the days of the status say about each piece
     */
    static List<Summary> own(List<Piece> counted, List<Piece> recent) {
        var pieces =
                counted.stream().collect(groupingBy(piece -> piece.question().criterion()));
        var judged =
                recent.stream().collect(groupingBy(piece -> piece.question().criterion()));
        return questions(counted.stream().map(Piece::question))
                .map(question -> {
                    var scores = judged.getOrDefault(question.criterion(), List.of()).stream()
                            .map(Piece::score)
                            .filter(Objects::nonNull)
                            .toList();
                    var counts = Counts.of(pieces.getOrDefault(question.criterion(), List.of()));
                    return new Summary(
                            question,
                            counts.met(),
                            counts.partlyMet(),
                            counts.notMet(),
                            counts.inconclusive(),
                            counts.notApplicable(),
                            null,
                            CriterionStatus.status(scores),
                            CriterionStatus.change(scores));
                })
                .toList();
    }

    static List<Summary> all(List<Piece> newestFirst, List<LeftOut> left) {
        var pieces = newestFirst.stream()
                .collect(groupingBy(piece -> piece.question().criterion()));
        return questions(Stream.concat(
                        newestFirst.stream().map(Piece::question), left.stream().map(LeftOut::question)))
                .map(question -> {
                    var asked = pieces.getOrDefault(question.criterion(), List.of());
                    var checked = asked.stream().map(Piece::item).collect(toSet());
                    var counts = Counts.of(asked);
                    return new Summary(
                            question,
                            counts.met(),
                            counts.partlyMet(),
                            counts.notMet(),
                            counts.inconclusive(),
                            counts.notApplicable(),
                            count(
                                    left,
                                    one -> one.question().criterion() == question.criterion()
                                            && !checked.contains(one.item())),
                            null,
                            null);
                })
                .toList();
    }

    /** One for each, by its id, in the words of the first. */
    private static Stream<Question> questions(Stream<Question> newestFirst) {
        var questions = new TreeMap<Long, Question>();
        newestFirst.forEach(question -> questions.putIfAbsent(question.criterion(), question));
        return questions.values().stream();
    }

    private record Counts(int met, int partlyMet, int notMet, int inconclusive, int notApplicable) {
        static Counts of(List<Piece> pieces) {
            var scores =
                    pieces.stream().map(Piece::score).filter(Objects::nonNull).toList();
            int met = count(scores, score -> score == 1);
            int notMet = count(scores, score -> score == 0);
            int inconclusive = count(pieces, piece -> piece.score() == null && piece.inconclusive());
            return new Counts(
                    met,
                    scores.size() - met - notMet,
                    notMet,
                    inconclusive,
                    pieces.size() - scores.size() - inconclusive);
        }
    }

    private static <T> int count(Collection<T> all, Predicate<T> which) {
        return Math.toIntExact(all.stream().filter(which).count());
    }
}
