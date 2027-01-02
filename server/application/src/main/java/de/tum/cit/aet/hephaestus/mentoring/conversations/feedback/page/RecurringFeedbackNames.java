package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningEntries.Entry;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Problem;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Question;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** What recurring feedback is called: the first learning entry that its question rests on, or else the question. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class RecurringFeedbackNames {
    private final CriterionAnswers answers;
    private final LearningEntries learning;
    private final OwnerScope owners;
    private final TransactionTemplate transactions;

    /** @param competency the first one that evidence for the entry counts for */
    record Named(
            String name, @Nullable Entry entry, @Nullable Entry competency) {}

    private record Read(Map<Long, Entry> entries, Map<Long, Entry> competencies) {}

    /** By the version of the question that each problem answers. */
    public Map<Long, Named> of(long workspace, Collection<Problem> problems) {
        var words = problems.stream().collect(Collectors.toMap(Problem::version, Problem::question, (one, _) -> one));
        var first = new HashMap<Long, Long>();
        answers.questions(workspace, words.keySet())
                .forEach((version, question) -> rests(question).forEach(entry -> first.put(version, entry)));
        var read = Objects.requireNonNull(transactions.execute(_ -> {
            owners.keepWorkspaceJob(workspace);
            return read(workspace, Set.copyOf(first.values()));
        }));
        return words.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, version -> {
            var id = first.get(version.getKey());
            var entry = id == null ? null : read.entries().get(id);
            return entry == null
                    ? new Named(version.getValue(), null, null)
                    : new Named(entry.name(), entry, read.competencies().get(id));
        }));
    }

    private static List<Long> rests(Question question) {
        return question.basedOn().stream().limit(1).toList();
    }

    private Read read(long workspace, Set<Long> ids) {
        if (ids.isEmpty()) return new Read(Map.of(), Map.of());
        var outcomes = learning.outcomes(workspace, ids);
        var all = learning
                .withIds(
                        workspace,
                        outcomes.values().stream().flatMap(Set::stream).collect(Collectors.toSet()))
                .stream()
                .filter(entry -> entry.type() == LearningType.COMPETENCY)
                .toList();
        var competencies = new HashMap<Long, Entry>();
        outcomes.forEach((id, counted) -> all.stream()
                .filter(one -> counted.contains(one.id()))
                .findFirst()
                .ifPresent(one -> competencies.put(id, one)));
        return new Read(
                learning.withIds(workspace, ids).stream().collect(Collectors.toMap(Entry::id, Function.identity())),
                competencies);
    }
}
