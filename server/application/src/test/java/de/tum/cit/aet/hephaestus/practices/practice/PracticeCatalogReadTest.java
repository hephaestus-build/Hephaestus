package de.tum.cit.aet.hephaestus.practices.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.practices.catalog.BundledStandards;
import de.tum.cit.aet.hephaestus.practices.catalog.ResearchPracticeRepository;
import de.tum.cit.aet.hephaestus.practices.contract.CatalogPractice;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.practices.contract.PracticeVersions;
import de.tum.cit.aet.hephaestus.practices.spi.WorkspaceReviewDefaultsProvider;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class PracticeCatalogReadTest extends BaseUnitTest {
    @Test
    void shouldReturnCurrentVisibleDefinitionsWhenEffectiveFeedbackModePermitsConversation() {
        var practices = mock(PracticeRepository.class);
        var versions = mock(PracticeVersionService.class);
        var defaults = mock(WorkspaceReviewDefaultsProvider.class);
        var group = new PracticeGroup();
        group.setFeedbackMode(FeedbackMode.AUTOMATIC);
        var hidden = new PracticeGroup();
        hidden.setShownToPeople(false);
        hidden.setFeedbackMode(FeedbackMode.AUTOMATIC);
        var explicit = practice("explicit", FeedbackMode.AUTOMATIC, null);
        var inherited = practice("inherited", null, group);
        when(defaults.rawDefaultFeedbackMode(7L)).thenReturn(FeedbackMode.OFF);
        when(practices.findAllForCatalog(7L))
                .thenReturn(List.of(
                        explicit,
                        practice("off", FeedbackMode.OFF, group),
                        inherited,
                        practice("hidden", FeedbackMode.AUTOMATIC, hidden),
                        practice("workspace-off", null, null)));
        var first = DefinitionTestFixtures.definition("Current explicit", "Current explicit criteria.");
        var second = DefinitionTestFixtures.definition("Current inherited", "Current inherited criteria.");
        when(versions.definitionOf(explicit.getCurrentVersion())).thenReturn(first);
        when(versions.definitionOf(inherited.getCurrentVersion())).thenReturn(second);

        assertThat(new PracticeReadService(
                                mock(PracticeVersions.class),
                                practices,
                                mock(PracticeVersionRepository.class),
                                versions,
                                defaults,
                                mock(ResearchPracticeRepository.class),
                                mock(BundledStandards.class))
                        .list(7))
                .containsExactly(
                        new CatalogPractice(
                                "explicit",
                                first.name(),
                                first.criteria(),
                                first.guidance().whyItMatters(),
                                first.guidance().whatGoodLooksLike(),
                                null,
                                null),
                        new CatalogPractice(
                                "inherited",
                                second.name(),
                                second.criteria(),
                                second.guidance().whyItMatters(),
                                second.guidance().whatGoodLooksLike(),
                                null,
                                null));
    }

    private static Practice practice(String slug, @Nullable FeedbackMode mode, @Nullable PracticeGroup group) {
        var practice = new Practice();
        practice.setSlug(slug);
        practice.setFeedbackMode(mode);
        practice.setGroup(group);
        practice.setCurrentVersion(TestEntities.practiceVersion());
        return practice;
    }
}
