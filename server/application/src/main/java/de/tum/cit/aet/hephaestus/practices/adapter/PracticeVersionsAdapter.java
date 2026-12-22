package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.practices.PracticeDrafts;
import de.tum.cit.aet.hephaestus.practices.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeVersion;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeVersions;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
class PracticeVersionsAdapter implements PracticeVersions {
    private final PracticeDrafts drafts;
    private final PracticeVersionRepository versions;

    @Override
    public Optional<Long> practiceId(long workspaceId, String slug) {
        return drafts.find(workspaceId, slug).map(Practice::getId);
    }

    @Override
    public Optional<VersionFacts> find(long workspaceId, long versionId) {
        return versions.findByIdAndWorkspaceId(versionId, workspaceId).map(PracticeVersionsAdapter::facts);
    }

    private static VersionFacts facts(PracticeVersion version) {
        var practice = version.getPractice();
        return new VersionFacts(
                Objects.requireNonNull(version.getId()),
                version.getNumber(),
                practice.getSlug(),
                practice.getState(),
                Objects.equals(version.getId(), practice.getCurrentVersion().getId()),
                version.getDefinition());
    }
}
