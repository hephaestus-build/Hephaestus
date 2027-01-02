package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckReaders;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.QuotesInText;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerEnd;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.FindingState;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewComparisonDTO.AnswerChange;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewComparisonDTO.AnswerChangeDTO;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewComparisonDTO.ComparedAnswerDTO;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewComparisonDTO.FindingChange;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewComparisonDTO.FindingChangeDTO;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewComparisonDTO.QuestionComparisonDTO;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewComparisonDTO.WorkflowComparisonDTO;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewComparisonRepository.Answer;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewComparisonRepository.Finding;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewComparisonRepository.Question;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewComparisonRepository.Subject;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class ReviewComparisons {
    private static final int CHANGE_LIMIT = 50;
    private final CheckReaders readers;
    private final ReviewComparisonRepository rows;
    private final QuotesInText quotes;

    ReviewComparisonDTO read(long workspace, long reader, UUID review) {
        return readers.withQuotes(
                        workspace,
                        reader,
                        access -> rows.item(workspace, review)
                                .filter(access::mayOpen)
                                .map(item -> compare(workspace, item, review, access)))
                .orElseThrow(() -> new EntityNotFoundException("Review", review.toString()));
    }

    private record Examination(String workflow, UUID review) {}

    private ReviewComparisonDTO compare(long workspace, long item, UUID review, QuoteAccess access) {
        var workflows = rows.workflows(workspace, item, review);
        var ids = new HashSet<UUID>();
        for (var workflow : workflows) {
            var previous = workflow.previous();
            if (previous != null) ids.add(previous.reviewId());
        }
        if (ids.isEmpty()) {
            return new ReviewComparisonDTO(workflows.stream()
                    .map(w -> new WorkflowComparisonDTO(w.key(), null, List.of(), List.of()))
                    .toList());
        }
        ids.add(review);
        var questions = rows.questions(workspace, item, review, ids, access).stream()
                .collect(Collectors.groupingBy(q -> new Examination(q.workflow(), q.review())));
        var found = rows.findings(workspace, item, ids, access);
        var visible =
                quotes.ofEach(workspace, found.stream().map(Finding::version).toList(), access);
        var findings = found.stream()
                .map(f -> f.saying(
                        Objects.requireNonNull(visible.get(f.version())).shown(f.statement())))
                .collect(Collectors.groupingBy(f -> new Examination(f.workflow(), f.review())));
        var result = new ArrayList<WorkflowComparisonDTO>();
        for (var workflow : workflows) {
            var previous = workflow.previous();
            if (previous == null) {
                result.add(new WorkflowComparisonDTO(workflow.key(), null, List.of(), List.of()));
                continue;
            }
            var before = new Examination(workflow.key(), previous.reviewId());
            var after = new Examination(workflow.key(), review);
            result.add(new WorkflowComparisonDTO(
                    workflow.key(),
                    previous,
                    questions(questions.getOrDefault(before, List.of()), questions.getOrDefault(after, List.of())),
                    findings(findings.getOrDefault(before, List.of()), findings.getOrDefault(after, List.of()))));
        }
        return new ReviewComparisonDTO(result);
    }

    private static List<QuestionComparisonDTO> questions(List<Question> before, List<Question> after) {
        var earlier = byCriterion(before);
        var later = byCriterion(after);
        var criteria = new LinkedHashSet<>(later.keySet());
        criteria.addAll(earlier.keySet());
        return criteria.stream()
                .map(id -> question(earlier.getOrDefault(id, List.of()), later.getOrDefault(id, List.of())))
                .toList();
    }

    private static Map<Long, List<Question>> byCriterion(List<Question> questions) {
        return questions.stream()
                .collect(Collectors.groupingBy(Question::criterion, LinkedHashMap::new, Collectors.toList()));
    }

    private static Map<Subject, Answer> answers(List<Question> rows) {
        var answers = new LinkedHashMap<Subject, Answer>();
        for (var row : rows) {
            var answer = row.answer();
            if (answer != null) answers.put(answer.subject(), answer);
        }
        return answers;
    }

    private static QuestionComparisonDTO question(List<Question> before, List<Question> after) {
        var question = after.isEmpty() ? before.getFirst() : after.getFirst();
        var earlier = answers(before);
        var later = answers(after);
        var subjects = new LinkedHashSet<>(later.keySet());
        subjects.addAll(earlier.keySet());
        var changes = new ArrayList<AnswerChangeDTO>();
        int added = 0;
        int changed = 0;
        int missing = 0;
        int unchanged = 0;
        for (var subject : subjects) {
            var a = earlier.get(subject);
            var b = later.get(subject);
            // Withholding one side must not turn its counterpart into a new or missing answer.
            if ((a != null && a.leaving()) || (b != null && b.leaving())) continue;
            AnswerChange change;
            if (a == null) {
                change = AnswerChange.NEW;
                added++;
            } else if (b == null) {
                change = AnswerChange.NOT_CHECKED;
                missing++;
            } else if (unchanged(a.result(), b.result())) {
                unchanged++;
                continue;
            } else {
                change = AnswerChange.ANSWER_CHANGED;
                changed++;
            }
            if (changes.size() < CHANGE_LIMIT) {
                changes.add(new AnswerChangeDTO(
                        change,
                        b == null ? null : b.id(),
                        subject.type(),
                        subject.key(),
                        (b == null ? Objects.requireNonNull(a) : b).requirement(),
                        a == null ? null : a.result(),
                        b == null ? null : b.result(),
                        endReason(a, after.isEmpty())));
            }
        }
        return new QuestionComparisonDTO(
                question.key(),
                question.question(),
                !before.isEmpty(),
                !after.isEmpty(),
                !before.isEmpty() && !after.isEmpty() && before.getFirst().version() != question.version(),
                unchanged,
                added,
                changed,
                missing,
                added + changed + missing - changes.size(),
                changes);
    }

    /** A new rubric label changes how we show an answer. Its stable key identifies the chosen option. */
    private static boolean unchanged(ComparedAnswerDTO before, ComparedAnswerDTO after) {
        return before.status() == after.status()
                && Objects.equals(before.optionKey(), after.optionKey())
                && equalNumber(before.value(), after.value())
                && equalNumber(before.total(), after.total());
    }

    private static boolean equalNumber(@Nullable BigDecimal before, @Nullable BigDecimal after) {
        return before == null ? after == null : after != null && before.compareTo(after) == 0;
    }

    private static @Nullable AnswerEnd endReason(@Nullable Answer earlier, boolean dropped) {
        if (earlier == null) return null;
        return dropped ? AnswerEnd.NO_LONGER_ASKED : earlier.end();
    }

    private static List<FindingChangeDTO> findings(List<Finding> before, List<Finding> after) {
        var active = new LinkedHashMap<UUID, Finding>();
        for (var f : before) {
            if (f.state() == FindingState.ACTIVE) active.put(f.id(), f);
        }
        var changes = new ArrayList<FindingChangeDTO>();
        for (var f : after) {
            var old = active.remove(f.id());
            if (f.state() == FindingState.ACTIVE) {
                changes.add(old == null ? finding(f, FindingChange.NEW) : finding(old, FindingChange.STILL_THERE));
            } else if (old != null) {
                changes.add(finding(
                        old, f.state() == FindingState.RESOLVED ? FindingChange.RESOLVED : FindingChange.WITHDRAWN));
            }
        }
        active.values().forEach(f -> changes.add(finding(f, FindingChange.NOT_CHECKED)));
        return changes;
    }

    private static FindingChangeDTO finding(Finding f, FindingChange change) {
        return new FindingChangeDTO(f.id(), f.kind(), f.severity(), f.statement(), f.type(), f.key(), change);
    }
}
