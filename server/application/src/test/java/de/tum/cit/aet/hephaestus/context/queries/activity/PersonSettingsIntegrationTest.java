package de.tum.cit.aet.hephaestus.context.queries.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class PersonSettingsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private PersonSettings settings;

    /** Each call of this test binds the workspace that it names. */
    @Autowired
    void callers(FixtureSql fixtures, PersonSettings settings) {
        this.settings = fixtures.asWorkspaceCaller(settings);
    }

    @Autowired
    private PersonDataService personData;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    private Workspace workspace = new Workspace();
    private long machine;
    private ProviderUser person = new ProviderUser();

    @BeforeEach
    void aWorkspaceWithAMachine() {
        workspace = createWorkspace(
                "person-settings",
                "Person settings",
                "person-settings",
                AccountType.ORG,
                persistUser("settings-owner"));
        person = persistUser("settings-machine");
        machine = Objects.requireNonNull(person.getId());
    }

    @Test
    void shouldMarkAndUnmarkAutomationOnlyInItsWorkspaceAndRecordEachChangeOnce() {
        Workspace other = createWorkspace(
                "person-settings-b",
                "Other settings",
                "person-settings-b",
                AccountType.ORG,
                persistUser("other-owner"));

        settings.markAutomated(workspace.getId(), machine, true);
        settings.markAutomated(workspace.getId(), machine, true);

        assertThat(settings.automated(workspace.getId())).containsExactly(machine);
        assertThat(settings.automated(other.getId())).isEmpty();
        assertThat(recordedChanges()).isEqualTo(1);

        settings.markAutomated(workspace.getId(), machine, false);

        assertThat(settings.automated(workspace.getId())).isEmpty();
        assertThat(recordedChanges()).isEqualTo(2);
    }

    @Test
    void shouldRecordWhenSomebodyWhoIsNoMemberIsHiddenAndShownAgain() {
        settings.hide(workspace.getId(), machine, true);
        settings.hide(workspace.getId(), machine, false);

        var changes = WorkspaceTestFixtures.readInWorkspace(
                jdbc,
                workspace.getId(),
                bound -> bound.queryForList(
                        "SELECT old_value || new_value FROM config_audit_event WHERE workspace_id=?"
                                + " AND entity_type='WORKSPACE_VISIBILITY' ORDER BY id",
                        String.class,
                        workspace.getId()));
        assertThat(changes)
                .containsExactly(
                        "{\"contributorHidden\":false}{\"contributorHidden\":true}",
                        "{\"contributorHidden\":true}{\"contributorHidden\":false}");
    }

    @ParameterizedTest
    @EnumSource(
            value = PersonDataRequest.State.class,
            names = {"ERASING", "FAILED"})
    void shouldRefuseAMarkFromTheAdmissionOfAnErasureUntilItsEnd(PersonDataRequest.State state) {
        long administrator = Objects.requireNonNull(
                persistOrganizationAdmin("Erasure administrator").getId());
        var identity =
                new PersonIdentity(person.getServerId(), person.getNativeId().toString(), null);
        var request = personData
                .preview(administrator, null, List.of(identity))
                .request()
                .getId();
        personData.requestErasure(request, administrator, true, false);
        jdbc.update("UPDATE person_data_request SET state=? WHERE id=?", state.name(), request);

        assertThatThrownBy(() -> settings.markAutomated(workspace.getId(), machine, true))
                .isInstanceOf(EntityNotFoundException.class);
        assertThat(settings.automated(workspace.getId())).isEmpty();

        if (state == PersonDataRequest.State.FAILED) personData.requestErasure(request, administrator, true, false);
        personData.run(request);
        assertThat(personData.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(settings.automated(workspace.getId())).isEmpty();
    }

    private long recordedChanges() {
        return Objects.requireNonNull(WorkspaceTestFixtures.readInWorkspace(
                jdbc,
                workspace.getId(),
                bound -> bound.queryForObject(
                        "SELECT count(*) FROM config_audit_event WHERE workspace_id=? AND entity_type='ACTIVITY_AUTOMATION'"
                                + " AND entity_id=?",
                        Long.class,
                        workspace.getId(),
                        String.valueOf(machine))));
    }
}
