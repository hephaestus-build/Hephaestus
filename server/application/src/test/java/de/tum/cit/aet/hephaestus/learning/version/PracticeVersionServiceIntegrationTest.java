package de.tum.cit.aet.hephaestus.learning.version;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.learning.practice.CatalogOriginPresenter;
import de.tum.cit.aet.hephaestus.learning.practice.Practice;
import de.tum.cit.aet.hephaestus.learning.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.testconfig.PracticeReviewDigests;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class PracticeVersionServiceIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    CatalogOriginPresenter presenter;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    JsonMapper mapper;

    private Practice create(String suffix) {
        var owner = persistUser("version-owner");
        var workspace = createWorkspace("version-" + suffix, "Versions", "version-org", AccountType.ORG, owner);
        WorkFixtures.active(workspace.getId(), new ItemKind("github.pull_request"));
        return versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "owned-" + suffix,
                new PracticeKind("pull_request"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));
    }

    @Test
    void shouldReadFileDigestsOnlyForAPackageInTheRequestedWorkspace(
            @Autowired WorkflowVersionService packages, @Autowired WorkflowVersionRepository rows) {
        var owner = persistUser("package-owner");
        var own = createWorkspace("package-own", "Own", "package-own-org", AccountType.ORG, owner);
        var other = createWorkspace("package-other", "Other", "package-other-org", AccountType.ORG, owner);
        var files = DefinitionTestFixtures.workflowFiles("Read once.");
        long foreign = packages.save(other.getId(), "hand-off", files, null);
        assertThat(rows.fileDigests(other.getId(), new Long[] {foreign}))
                .extracting(WorkflowVersionRepository.FileDigest::getPath)
                .containsExactlyInAnyOrderElementsOf(files.keySet());
        assertThat(rows.fileDigests(own.getId(), new Long[] {foreign})).isEmpty();
    }

    @Test
    void shouldKeepPinnedHistoryButChangeTheDigestWhenOnlyTheNameChanges() {
        Practice practice = create("name");
        var first = practice.getCurrentVersion();
        var definition = versions.definitionOf(first);
        var second = versions.append(practice, DefinitionTestFixtures.rename(definition, "New display name"), null);
        assertThat(second.getNumber()).isEqualTo(2);
        assertThat(second.getName()).isEqualTo("New display name");
        assertThat(second.getReviewDigest()).isNotEqualTo(first.getReviewDigest());
        assertThat(first.getMeaningKey()).isEqualTo(first.getId());
        assertThat(second.getMeaningKey()).isEqualTo(second.getId());
        assertThat(versions.definitionOf(first)).isEqualTo(definition);
        assertThat(presenter.viewCurrent(practice).changed()).containsExactly(PracticeDefinitionField.NAME);
        assertThat(presenter.viewCurrent(practice).reviewChanged()).isTrue();
        assertThat(presenter.history(practice))
                .extracting(version -> version.number())
                .containsExactly(2, 1);
    }

    @Test
    void shouldChangeTheDigestWhenCriteriaChange() {
        Practice practice = create("criteria");
        var first = practice.getCurrentVersion();
        var second = versions.append(
                practice, DefinitionTestFixtures.definition("Describe the change", "Different criteria."), null);
        assertThat(second.getReviewDigest()).startsWith("v7:").hasSize(67).isNotEqualTo(first.getReviewDigest());
        assertThat(presenter.viewCurrent(practice).changed()).containsExactly(PracticeDefinitionField.CRITERIA);
        assertThat(presenter.viewCurrent(practice).reviewChanged()).isTrue();
    }

    @Test
    void shouldKeepTheDigestAcrossOtherGuidanceEventAndDeliveryEdits() {
        var practice = create("presentation");
        var original = practice.getCurrentVersion();
        var definition = versions.definitionOf(original);
        var edited = new PracticeDefinition(
                definition.name(),
                new ReviewOn(List.of(), Map.of()),
                definition.appliesWhen(),
                definition.about(),
                definition.reads(),
                definition.reviewedBy(),
                definition.criteria(),
                definition.script(),
                false,
                new PracticeGuidance(definition.guidance().whyItMatters(), "Updated guidance.", null, null, null));
        var appended = versions.append(practice, edited, null);
        assertThat(appended.getReviewDigest()).isEqualTo(original.getReviewDigest());
        assertThat(appended.getId()).isNotEqualTo(original.getId());
        assertThat(appended.getMeaningKey()).isEqualTo(original.getMeaningKey());
        assertThat(presenter.viewCurrent(practice).reviewChanged()).isFalse();
        assertThat(presenter.viewCurrent(practice).changed())
                .containsExactly(
                        PracticeDefinitionField.REVIEW_ON,
                        PracticeDefinitionField.COMMENT_AT_PLACE,
                        PracticeDefinitionField.GUIDANCE);
    }

    @Test
    void shouldChangeTheDigestWhenOnlyTheReasonGivenToTheReviewerChanges() {
        var definition = (ObjectNode) mapper.valueToTree(DefinitionTestFixtures.definition());
        var original = PracticeReviewDigests.of(definition);
        var guidance = (ObjectNode) definition.get("guidance");
        guidance.put("whyItMatters", "It helps the next reader.");
        assertThat(PracticeReviewDigests.of(definition)).isNotEqualTo(original);
        guidance.putNull("whyItMatters");
        assertThat(PracticeReviewDigests.of(definition)).isNotEqualTo(original);
    }

    @Test
    void shouldDistinguishUnknownHistoricalAboutFromExplicitNobodyInTheDatabaseDigest() {
        var historical = (ObjectNode) mapper.valueToTree(DefinitionTestFixtures.definition());
        historical.remove("about");
        var nobody = historical.deepCopy();
        nobody.putNull("about");
        assertThat(PracticeReviewDigests.of(historical)).isNotEqualTo(PracticeReviewDigests.of(nobody));
        assertThat(historical.has("about")).isFalse();
    }
}
