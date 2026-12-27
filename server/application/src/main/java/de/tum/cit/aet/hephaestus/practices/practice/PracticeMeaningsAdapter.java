package de.tum.cit.aet.hephaestus.practices.practice;

import static java.util.stream.Collectors.toUnmodifiableMap;

import de.tum.cit.aet.hephaestus.practices.contract.MeaningKeys;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeMeanings;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository.VersionMeaning;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
class PracticeMeaningsAdapter implements PracticeMeanings {
    private final PracticeVersionRepository versions;
    private final ReviewPracticeFilterRepository filters;

    @Override
    public Set<Long> withCurrentMeaning(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Set.of();
        return Set.copyOf(filters.versionsWithCurrentMeaning(workspaceId, versionIds.toArray(Long[]::new)));
    }

    @Override
    public MeaningKeys keys(long workspaceId, Set<Long> practiceIds) {
        if (practiceIds.isEmpty()) return new MeaningKeys(Map.of());
        return new MeaningKeys(versions.findMeanings(workspaceId, practiceIds).stream()
                .collect(toUnmodifiableMap(VersionMeaning::versionId, VersionMeaning::meaningKey)));
    }
}
