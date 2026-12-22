package de.tum.cit.aet.hephaestus.platform.web;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ProductionRoutes;
import java.util.Collections;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.web.MockHttpServletRequest;

class RequestRoutesTest extends BaseUnitTest {

    private static final RequestRoutes ROUTES = ProductionRoutes.create();

    @ParameterizedTest
    @ValueSource(strings = {"GET", "HEAD"})
    void shouldFindTheMethodThatAnswersAndLeaveTheRequestAsItWas(String method) {
        var request = new MockHttpServletRequest(method, "/api/workspaces/demo/sync/events");
        request.setAttribute("kept", "value");

        var route = Objects.requireNonNull(ROUTES.find(request));

        assertThat(route.getMethod().getName()).isEqualTo("events");
        assertThat(Collections.list(request.getAttributeNames())).containsExactly("kept");
    }

    @Test
    void shouldListTheMethodsOfAPathThatNoneOfThemTakes() {
        var request = new MockHttpServletRequest("DELETE", "/api/workspaces/demo/sync/events");

        assertThat(ROUTES.find(request)).isNull();
        assertThat(ROUTES.onPath(request))
                .singleElement()
                .satisfies(route -> assertThat(route.getMethod().getName()).isEqualTo("events"));
    }

    @Test
    void shouldFindNothingOnAPathWithoutARoute() {
        var request = new MockHttpServletRequest("GET", "/api/no-such-route");

        assertThat(ROUTES.find(request)).isNull();
        assertThat(ROUTES.onPath(request)).isEmpty();
    }
}
