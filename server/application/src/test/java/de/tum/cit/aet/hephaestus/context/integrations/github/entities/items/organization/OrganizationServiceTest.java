package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;

class OrganizationServiceTest extends BaseUnitTest {

    private static final long PROVIDER_ID = 1L;
    private static final long GROUP_ID = 42L;

    @Mock
    private OrganizationRepository organizations;

    @InjectMocks
    private OrganizationService service;

    @Test
    void shouldTakeTheLoginFromTheOrganizationThatHadItBefore() {
        Organization group = organization(5L, GROUP_ID, "course/intro");
        Organization before = organization(6L, 43L, "course/renamed");
        when(organizations.findByNativeIdAndServerId(GROUP_ID, PROVIDER_ID)).thenReturn(Optional.of(group));
        when(organizations.findByLoginIgnoreCaseAndServerId("course/renamed", PROVIDER_ID))
                .thenReturn(Optional.of(before));

        service.upsertIdentity(GROUP_ID, "course/renamed", PROVIDER_ID);

        assertThat(before.getLogin()).isEqualTo("RENAMED_6");
        assertThat(group.getLogin()).isEqualTo("course/renamed");
        // The database refuses the login while the other row has it.
        var order = inOrder(organizations);
        order.verify(organizations).saveAndFlush(before);
        order.verify(organizations).insertIfAbsent(GROUP_ID, PROVIDER_ID, "course/renamed");
        order.verify(organizations).saveAndFlush(group);
    }

    private static Organization organization(long id, long nativeId, String login) {
        Organization organization = new Organization();
        organization.setId(id);
        organization.setNativeId(nativeId);
        organization.setServerId(PROVIDER_ID);
        organization.setLogin(login);
        return organization;
    }
}
