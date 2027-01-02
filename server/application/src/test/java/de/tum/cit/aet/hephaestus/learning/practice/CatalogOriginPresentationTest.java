package de.tum.cit.aet.hephaestus.learning.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.auth.AccountReferenceService;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackModeSource;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.learning.spi.WorkspaceReviewDefaults;
import de.tum.cit.aet.hephaestus.learning.spi.WorkspaceReviewDefaultsProvider;
import de.tum.cit.aet.hephaestus.learning.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.learning.version.PracticePublications;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.learning.version.dto.PracticeVersionDTO;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class CatalogOriginPresentationTest extends BaseUnitTest {
    @Test
    void shouldPresentAPracticeWithTheModeItInheritsFromTheInstance() {
        var versions = mock(PracticeVersionService.class);
        var defaults = mock(WorkspaceReviewDefaultsProvider.class);
        var version = TestEntities.practiceVersion();
        var practice = new Practice();
        practice.setId(9007199254740993L);
        practice.setSlug("local");
        practice.setKind(new PracticeKind("pull_request"));
        practice.setCurrentVersion(version);
        practice.setCreatedAt(Instant.EPOCH);
        var current = new PracticeVersionDTO(
                "12",
                1,
                "Local practice",
                DefinitionTestFixtures.definition(),
                "v6:" + "a".repeat(64),
                Instant.EPOCH,
                null,
                List.of(),
                false,
                null,
                null,
                null);
        when(versions.view(version, null, null, null)).thenReturn(current);
        when(defaults.forWorkspace(10L)).thenReturn(WorkspaceReviewDefaults.UNSET);
        var dto = new CatalogOriginPresenter(
                        new PracticeDeletionTags(mock(PracticeRepository.class), defaults, mock()),
                        versions,
                        defaults,
                        mock(PracticeVersionRepository.class),
                        mock(AccountReferenceService.class),
                        mock(),
                        mock(PracticeVersionStatuses.class),
                        mock(PracticePublications.class))
                .present(10L, practice);
        assertThat(dto.id()).isEqualTo("9007199254740993");
        assertThat(dto.currentVersion()).isEqualTo(current);
        assertThat(dto.feedbackMode().effective()).isEqualTo(FeedbackMode.AUTOMATIC);
        assertThat(dto.feedbackMode().source()).isEqualTo(FeedbackModeSource.INSTANCE);
    }
}
