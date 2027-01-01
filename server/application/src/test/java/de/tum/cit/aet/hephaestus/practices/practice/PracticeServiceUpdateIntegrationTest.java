package de.tum.cit.aet.hephaestus.practices.practice;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.practices.practice.dto.UpdatePracticeRequestDTO;
import de.tum.cit.aet.hephaestus.practices.spi.PracticeKind;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.StalePracticeVersionException;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class PracticeServiceUpdateIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    CatalogOriginPresenter presenter;

    @Autowired
    PracticeVersionService versions;

    @Autowired
    PracticeService service;

    @Test
    @WithAdminUser
    void shouldRejectAStaleVersionWithoutAppendingAnotherVersion() {
        var owner = persistUser("admin");
        var workspace = createWorkspace("edit-stale", "Edits", "edit-org", AccountType.ORG, owner);
        WorkFixtures.active(workspace.getId(), new ItemKind("github.pull_request"));
        var practice = versions.create(new PracticeVersionService.NewPractice(
                workspace.getId(),
                "edit-practice",
                new PracticeKind("change"),
                DefinitionTestFixtures.definition(),
                null,
                0,
                null));
        String initialId =
                Objects.requireNonNull(practice.getCurrentVersion().getId()).toString();
        var ctx = WorkspaceContext.fromWorkspace(workspace, Set.of(), null);
        assertThatThrownBy(() -> service.updatePractice(
                        ctx,
                        practice.getSlug(),
                        new UpdatePracticeRequestDTO(
                                DefinitionTestFixtures.authoring(DefinitionTestFixtures.rename(
                                        DefinitionTestFixtures.definition(), "New display name")),
                                "9223372036854775807",
                                null)))
                .isInstanceOf(StalePracticeVersionException.class);
        assertThat(service.getPractice(ctx, practice.getSlug())
                        .getCurrentVersion()
                        .getId())
                .hasToString(initialId);
        assertThat(presenter.history(practice)).hasSize(1);
    }
}
