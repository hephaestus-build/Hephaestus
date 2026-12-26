package de.tum.cit.aet.hephaestus.practices.version;

import static java.util.stream.Collectors.toMap;

import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository.VersionQuestion;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/** Finds when a practice first asked something else than one of its versions. */
public final class QuestionChanges {
    private QuestionChanges() {}

    /** @param history every version of the practices that own {@code versionIds}, in any order */
    public static Map<Long, Instant> first(Set<Long> versionIds, Collection<VersionQuestion> history) {
        var byId = history.stream().collect(toMap(VersionQuestion::id, Function.identity()));
        Map<Long, Instant> changed = new HashMap<>();
        for (long versionId : versionIds) {
            var asked = byId.get(versionId);
            if (asked == null) continue;
            history.stream()
                    .filter(later -> later.practiceId() == asked.practiceId()
                            && later.number() > asked.number()
                            && !later.proposed()
                            && !later.reviewDigest().equals(asked.reviewDigest()))
                    .min(Comparator.comparingInt(VersionQuestion::number))
                    .ifPresent(later -> changed.put(versionId, later.createdAt()));
        }
        return Map.copyOf(changed);
    }
}
