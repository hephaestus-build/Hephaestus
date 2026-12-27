package de.tum.cit.aet.hephaestus.practices.version;

import static java.util.Comparator.comparingLong;
import static java.util.Comparator.naturalOrder;
import static java.util.Comparator.nullsLast;

import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository.VersionQuestion;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/** Finds when a practice in use first asked something else than one of its versions. */
public final class QuestionChanges {
    private QuestionChanges() {}

    /** @param history every version of the practices that own {@code versionIds} with its uses, in any order */
    public static Map<Long, Instant> first(Set<Long> versionIds, Collection<VersionQuestion> history) {
        Map<Long, Instant> changed = new HashMap<>();
        for (long versionId : versionIds) {
            history.stream()
                    .filter(row -> row.id() == versionId)
                    .min(Comparator.comparing(VersionQuestion::useId, nullsLast(naturalOrder())))
                    .flatMap(asked -> history.stream()
                            .filter(later -> later.practiceId() == asked.practiceId()
                                    && later.meaningKey() != asked.meaningKey()
                                    && isUseAfter(later, asked))
                            .min(comparingLong(later -> Objects.requireNonNull(later.useId()))))
                    .ifPresent(later -> changed.put(versionId, Objects.requireNonNull(later.usedAt())));
        }
        return Map.copyOf(changed);
    }

    /** A version that was never in use has only its number to say what came later. */
    private static boolean isUseAfter(VersionQuestion later, VersionQuestion asked) {
        var use = later.useId();
        if (use == null) return false;
        var from = asked.useId();
        return from == null ? later.number() > asked.number() : use > from;
    }
}
