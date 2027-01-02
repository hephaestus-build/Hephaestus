package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page;

import de.tum.cit.aet.hephaestus.context.actions.text.FeedbackTextPolicy;
import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringCards.Card;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringFeedbackRows.RecurringFeedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.Conversations;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringPermission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Conclusion;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Problem;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Written;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * When the same question was not met on several pieces of work of a person, Hephaestus writes one text about them for
 * that person. What is due is read from the answers each time, so a lost message loses nothing and a pause leaves
 * nothing behind.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NOT_SUPPORTED)
public class DueRecurringFeedback implements RecurringFeedbackTexts {
    /** One piece of work shows no habit. */
    static final int WORK_NEEDED = 2;

    static final Duration LOOKBACK = Duration.ofDays(90);

    /** The shortest time between two texts about one question. */
    static final Duration BETWEEN = Duration.ofDays(14);

    private static final int HEADLINE_LENGTH = 255;
    private static final int NEXT_STEP_LENGTH = 2000;
    private static final int TEXT_LENGTH = 8000;

    private final CriterionAnswers answers;
    private final RecurringCards cards;
    private final RecurringFeedbackRows rows;
    private final RecurringFeedbackNames names;
    private final ProductReferenceQuery items;
    private final ProductItemQuery work;
    private final MentoringPermission permission;
    private final ItemPlans plans;
    private final Removals removals;
    private final TransactionTemplate transactions;
    private final Clock clock;

    private record Basis(
            long criterion,
            UUID id,
            List<Problem> problems,
            @Nullable UUID replaces) {}

    @Override
    public List<Due> due(long workspace, long account) {
        var found = bases(workspace, account);
        if (found.isEmpty()) return List.of();
        var named = names.of(
                workspace,
                found.stream().map(basis -> basis.problems().getFirst()).toList());
        var labels = items.modelLabels(
                workspace,
                found.stream()
                        .flatMap(basis -> basis.problems().stream())
                        .map(Problem::item)
                        .collect(Collectors.toSet()));
        return found.stream()
                .map(basis -> {
                    var newest = basis.problems().getFirst();
                    return new Due(
                            basis.id(),
                            Objects.requireNonNull(named.get(newest.version())).name(),
                            newest.question(),
                            basis.problems().stream()
                                    .map(problem -> new Work(
                                            problem.item(),
                                            labels.get(problem.item()),
                                            problem.at(),
                                            problem.answer(),
                                            problem.findings().stream()
                                                    .map(Conclusion::statement)
                                                    .toList()))
                                    .toList());
                })
                .toList();
    }

    @Override
    public Optional<String> save(long workspace, long account, UUID id, Text text, @Nullable Set<String> looked) {
        if (rows.exists(workspace, account, id)) return Optional.empty();
        var refused = refusal(text);
        if (refused != null) return Optional.of(refused);
        var basis = bases(workspace, account).stream()
                .filter(one -> one.id().equals(id))
                .findFirst();
        if (basis.isEmpty()) return Optional.of("This feedback is no longer due. Do not write it again.");
        boolean saved = Boolean.TRUE.equals(transactions.execute(_ -> {
            if (!removals.holdForAccount(account, Removals.AccountWrite.CONTENT)) return false;
            var feedback = new RecurringFeedback(
                    id,
                    workspace,
                    account,
                    basis.get().criterion(),
                    text.headline().strip(),
                    text.text().strip(),
                    text.nextStep().strip(),
                    clock.instant().truncatedTo(ChronoUnit.MICROS),
                    null,
                    basis.get().replaces(),
                    basis.get().problems().stream().map(Problem::check).collect(Collectors.toSet()));
            rows.add(feedback, restsOn(workspace, basis.get(), looked));
            return true;
        }));
        return saved ? Optional.empty() : Optional.of("This person can no longer get feedback.");
    }

    @Override
    public void forget(long workspace, Set<String> looked) {
        var names = new HashSet<>(looked);
        names.add(Looked.unknown(workspace));
        rows.deleteResting(workspace, names);
    }

    /** The answers say whose words of their own work they used. The text can rest on everything else that was looked at. */
    private static Set<String> restsOn(long workspace, Basis basis, @Nullable Set<String> looked) {
        if (looked == null) return Set.of(Looked.unknown(workspace));
        var own = basis.problems().stream()
                .map(problem -> Looked.item(problem.item()))
                .collect(Collectors.toSet());
        return looked.stream().filter(name -> !own.contains(name)).collect(Collectors.toUnmodifiableSet());
    }

    private static @Nullable String refusal(Text text) {
        if (text.headline().strip().length() > HEADLINE_LENGTH)
            return "Write a headline of at most " + HEADLINE_LENGTH + " characters.";
        if (text.nextStep().strip().length() > NEXT_STEP_LENGTH)
            return "Write a next step of at most " + NEXT_STEP_LENGTH + " characters.";
        if (text.headline().length() + text.text().length() + text.nextStep().length() > TEXT_LENGTH)
            return "Write a shorter text.";
        // The writer saw no quote of the work, so it may cite no link either.
        var broken = FeedbackTextPolicy.suppliedBy(List.of())
                .refusal(Map.of("headline", text.headline(), "text", text.text(), "nextStep", text.nextStep()));
        return broken == null ? null : broken.repair();
    }

    private List<Basis> bases(long workspace, long account) {
        if (permission.off(workspace, null, Conversations.PRIVATE).isPresent()
                || plans.quietUntil(workspace, account) != null) return List.of();
        var now = clock.instant();
        var unmet = answers.unmet(workspace, account, now.minus(LOOKBACK));
        if (unmet.isEmpty()) return List.of();
        var previous = cards.newest(workspace, account);
        var found = new ArrayList<Basis>();
        for (long criterion : unmet) {
            var basis = basis(workspace, account, criterion, previous.get(criterion), now);
            if (basis != null) found.add(basis);
        }
        found.sort((one, other) -> other.problems()
                .getFirst()
                .at()
                .compareTo(one.problems().getFirst().at()));
        return found;
    }

    private @Nullable Basis basis(long workspace, long account, long criterion, @Nullable Card previous, Instant now) {
        var since = now.minus(LOOKBACK);
        if (previous != null) {
            var prepared = previous.feedback().preparedAt();
            if (prepared.plus(BETWEEN).isAfter(now)) return null;
            var closure = previous.closure();
            var until = closure == null ? prepared : closure.at();
            // What the last text rests on, or what came before it was closed, shows nothing new.
            if (until.isAfter(since)) since = until.plusNanos(1000);
        }
        var problems = standing(workspace, account, criterion, since, now);
        if (problems.size() < WORK_NEEDED || problems.stream().allMatch(Problem::backfill)) return null;
        var question = answers.questions(workspace, Set.of(problems.getFirst().version()))
                .get(problems.getFirst().version());
        if (question == null || !question.asked()) return null;
        return new Basis(
                criterion,
                id(workspace, account, criterion, problems),
                problems,
                previous == null || previous.closure() != null
                        ? null
                        : previous.feedback().id());
    }

    /**
     * Without what the person disputes, without answers to a question that now has other words, and without work that
     * another contributor keeps from AI.
     */
    private List<Problem> standing(long workspace, long account, long criterion, Instant since, Instant now) {
        var problems = answers.problems(workspace, account, criterion, since);
        if (problems.size() < WORK_NEEDED) return List.of();
        var courses = answers.courses(
                workspace,
                account,
                problems.stream()
                        .map(problem -> new Written(problem.check(), criterion, now, Set.of(problem.check())))
                        .toList());
        var readable = work.readableByAi(
                workspace, problems.stream().map(Problem::item).collect(Collectors.toSet()));
        return problems.stream()
                .filter(problem -> readable.contains(problem.item()))
                .filter(problem -> {
                    var course = courses.get(problem.check());
                    return course != null
                            && course.closed().isEmpty()
                            && course.disagreement() == null
                            && course.questionChangedAt() == null;
                })
                .toList();
    }

    private static UUID id(long workspace, long account, long criterion, List<Problem> problems) {
        var basis = workspace + "/" + account + "/" + criterion + "/"
                + problems.stream()
                        .map(problem -> problem.check().toString())
                        .sorted()
                        .collect(Collectors.joining(","));
        return UUID.nameUUIDFromBytes(basis.getBytes(StandardCharsets.UTF_8));
    }
}
