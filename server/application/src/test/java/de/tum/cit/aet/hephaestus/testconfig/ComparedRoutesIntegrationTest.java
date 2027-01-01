package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.web.ApiPath;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.server.PathContainer;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

class ComparedRoutesIntegrationTest extends BaseIntegrationTest {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlers;

    @Test
    void theAnswersOfEveryConnectionsRouteAreComparedWithTheSpecification() {
        List<String> routes = handlers.getHandlerMethods().entrySet().stream()
                .filter(route -> route.getValue()
                        .getBeanType()
                        .getPackageName()
                        .startsWith("de.tum.cit.aet.hephaestus.context.connections"))
                .flatMap(route -> route.getKey().getPatternValues().stream())
                .map(ApiPath::relative)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        assertThat(routes)
                .contains("/workspaces/{workspaceSlug}/connections/{id}")
                .allMatch(
                        route -> ApiWebTestClient.COMPARISON.compares(PathContainer.parsePath(route)),
                        "is in an area of ApiWebTestClient.COMPARED");
    }
}
