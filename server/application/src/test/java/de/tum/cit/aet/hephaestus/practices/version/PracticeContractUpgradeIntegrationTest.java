package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.practices.practice.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class PracticeContractUpgradeIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    CatalogOriginPresenter presenter;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    PracticeVersionRepository history;

    @Autowired
    PracticeRepository practices;

    @Autowired
    JsonMapper mapper;

    @Test
    void shouldPreserveAnEarlierVersionWithARetiredSource() {
        var owner = persistUser("version-owner");
        var workspace = createWorkspace("version-contract", "Versions", "version-org", AccountType.ORG, owner);
        var authored = DefinitionTestFixtures.definition();
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(), "owned-contract", new ItemKind("scm.pull_request"), authored, null, 0, null));
        var recorded = (ObjectNode) mapper.valueToTree(authored);
        ((ObjectNode) recorded.path("reads").path("sources").get(0)).put("source", "workspace.project-inventory");
        var legacy = history.saveAndFlush(TestEntities.version(practice, 2, recorded, null));
        practice.setCurrentVersion(legacy);
        practices.saveAndFlush(practice);
        var previousBytes = legacy.getDefinition();
        var previousId = Objects.requireNonNull(legacy.getId());
        assertThatThrownBy(() -> versions.append(practice, versions.definitionOf(legacy), null))
                .isInstanceOf(IllegalArgumentException.class);
        var appended = versions.append(practice, authored, null);
        var retained = history.findById(previousId).orElseThrow();
        assertThat(retained.getDefinition()).isEqualTo(previousBytes);
        assertThat(versions.definitionOf(retained)
                        .reads()
                        .sources()
                        .getFirst()
                        .source()
                        .value())
                .isEqualTo("workspace.project-inventory");
        assertThat(appended.getNumber()).isEqualTo(3);
        assertThat(versions.definitionOf(appended).reads()).isEqualTo(authored.reads());
        assertThat(versions.definitionOf(appended).criteria())
                .isEqualTo(versions.definitionOf(retained).criteria());
        assertThat(versions.definitionOf(appended).guidance())
                .isEqualTo(versions.definitionOf(retained).guidance());
        assertThat(practices
                        .findByWorkspaceIdAndSlug(workspace.getId(), practice.getSlug())
                        .orElseThrow()
                        .getCurrentVersion()
                        .getId())
                .isEqualTo(appended.getId());
        assertThat(presenter.history(practice))
                .extracting(version -> version.number())
                .containsExactly(3, 2, 1);
    }
}
