package de.tum.cit.aet.hephaestus.work.activity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

class PersonSettingsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private PersonSettings settings;

    @Autowired
    private PersonDataService personData;

    @Autowired
    private JdbcTemplate jdbc;

    private Workspace workspace = new Workspace();
    private User machine = new User();

    @BeforeEach
    void setUp() {
        String slug = "automation-" + UUID.randomUUID();
        workspace = createWorkspace(slug, "Automation", slug, AccountType.ORG, persistUser("owner-" + slug));
        machine = persistUser("machine-" + slug);
    }

    @Test
    void shouldMarkAnAccountAsAutomationInBothDirectionsAndAuditEachChange() {
        settings.markAutomated(workspace.getId(), machine.getId(), true);
        assertThat(settings.automated(workspace.getId())).containsExactly(machine.getId());

        settings.markAutomated(workspace.getId(), machine.getId(), true);
        settings.markAutomated(workspace.getId(), machine.getId(), false);

        assertThat(settings.automated(workspace.getId())).isEmpty();
        assertThat(jdbc.queryForList(
                        "SELECT entity_type FROM config_audit_event WHERE workspace_id = ? AND entity_id = ?",
                        String.class,
                        workspace.getId(),
                        machine.getId().toString()))
                .containsExactly("ACTIVITY_AUTOMATION", "ACTIVITY_AUTOMATION");
    }

    @ParameterizedTest
    @EnumSource(
            value = PersonDataRequest.State.class,
            names = {"ERASING", "FAILED"})
    void shouldRefuseANewMarkFromTheAdmissionOfAnErasureToItsEnd(PersonDataRequest.State state) {
        long administrator = Objects.requireNonNull(
                persistInstanceAdmin("Erasure administrator").getId());
        UUID requestId = personData
                .preview(
                        administrator,
                        null,
                        List.of(new PersonIdentity(
                                machine.getProviderId(), machine.getNativeId().toString(), null)))
                .request()
                .getId();
        personData.requestErasure(requestId, administrator, true, false);
        jdbc.update("UPDATE person_data_request SET state = ? WHERE id = ?", state.name(), requestId);

        assertThatThrownBy(() -> settings.markAutomated(workspace.getId(), machine.getId(), true))
                .isInstanceOf(EntityNotFoundException.class);
        assertThat(settings.automated(workspace.getId())).isEmpty();

        if (state == PersonDataRequest.State.FAILED) personData.requestErasure(requestId, administrator, true, false);
        personData.run(requestId);

        assertThat(personData.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(settings.automated(workspace.getId())).isEmpty();
    }
}
