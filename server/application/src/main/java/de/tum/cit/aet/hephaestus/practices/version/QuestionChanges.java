package de.tum.cit.aet.hephaestus.practices.version;

import static java.util.Comparator.comparingLong;

import de.tum.cit.aet.hephaestus.practices.contract.VersionAt;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository.VersionQuestion;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Finds when a practice in use first asked something else than one of its versions asked at some time. */
public final class QuestionChanges {
    private QuestionChanges() {}

    /** @param history every version of the practices that own {@code asked} with its uses, in any order */
    public static Map<VersionAt, Instant> first(Set<VersionAt> asked, Collection<VersionQuestion> history) {
        Map<VersionAt, Instant> changed = new HashMap<>();
        for (var at : asked) {
            var uses =
                    history.stream().filter(row -> row.id() == at.versionId()).toList();
            if (uses.isEmpty()) continue;
            var from = useAt(uses, at.at());
            history.stream()
                    .filter(later -> later.practiceId() == from.practiceId()
                            && later.meaningKey() != from.meaningKey()
                            && isUseAfter(later, from))
                    .min(comparingLong(later -> Objects.requireNonNull(later.useId())))
                    .ifPresent(later -> changed.put(at, Objects.requireNonNull(later.usedAt())));
        }
        return Map.copyOf(changed);
    }

    /** The use that counted at that time. A trial checks a version before its first use, so that one counts then. */
    private static VersionQuestion useAt(List<VersionQuestion> uses, Instant at) {
        if (uses.getFirst().useId() == null) return uses.getFirst();
        var inOrder = uses.stream()
                .sorted(comparingLong(use -> Objects.requireNonNull(use.useId())))
                .toList();
        return inOrder.reversed().stream()
                .filter(use -> !Objects.requireNonNull(use.usedAt()).isAfter(at))
                .findFirst()
                .orElse(inOrder.getFirst());
    }

    /** A version that was never in use has only its number to say what came later. */
    private static boolean isUseAfter(VersionQuestion later, VersionQuestion asked) {
        var use = later.useId();
        if (use == null) return false;
        var from = asked.useId();
        return from == null ? later.number() > asked.number() : use > from;
    }
}
