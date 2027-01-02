package de.tum.cit.aet.hephaestus.platform.runtime;

import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.reactive.server.WebTestClient;

@WithUser
class UnknownFilterInterceptorIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private WebTestClient http;

    @Test
    void shouldRefuseAnUnknownFilterAtTheAddressesOfWorkActivityPeopleAndTools() {
        createWorkspace("unknown-filters", "Filters", "unknown-filters", AccountType.ORG, persistUser("testuser"));
        for (var address : List.of("/work/items", "/work/overview", "/people", "/tools"))
            http.get()
                    .uri("/workspaces/unknown-filters" + address + "?nothing=1")
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isBadRequest()
                    .expectBody()
                    .jsonPath("$.detail")
                    .isEqualTo("This address has no such filter. Check the address.");
    }
}
