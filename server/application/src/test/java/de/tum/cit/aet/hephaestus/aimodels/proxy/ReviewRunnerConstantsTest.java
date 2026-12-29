package de.tum.cit.aet.hephaestus.aimodels.proxy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.gateway.SandboxGatewayProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.DefaultValue;

class ReviewRunnerConstantsTest extends BaseUnitTest {
    @Test
    @DisplayName("the gateway's rate lets a review renew its most calls in flight every 15 seconds")
    void shouldLetAReviewRenewItsCallsWhenTheGatewayLimitsItsRate() throws NoSuchMethodException {
        var parameter = SandboxGatewayProperties.class.getRecordComponents()[2];
        String rate = parameter
                .getAccessor()
                .getDeclaringClass()
                .getDeclaredConstructors()[0]
                .getParameters()[2]
                .getAnnotation(DefaultValue.class)
                .value()[0];

        assertThat(parameter.getName()).isEqualTo("requestsPerMinute");
        assertThat(Integer.parseInt(rate)).isEqualTo(4 * ProxyCallsInFlight.REVIEW_CALLS);
    }
}
