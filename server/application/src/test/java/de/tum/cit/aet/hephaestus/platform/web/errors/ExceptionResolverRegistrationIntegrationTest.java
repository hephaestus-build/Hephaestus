package de.tum.cit.aet.hephaestus.platform.web.errors;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.web.servlet.handler.HandlerExceptionResolverComposite;
import org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver;

/** The unit tests register the resolver themselves. Spring Boot drops it when a second registration bean exists. */
class ExceptionResolverRegistrationIntegrationTest extends BaseIntegrationTest {

    @Autowired
    @Qualifier("handlerExceptionResolver")
    private HandlerExceptionResolverComposite resolvers;

    @Test
    void shouldAnswerExceptionsWithTheResolverOfTheApplication() {
        assertThat(resolvers.getExceptionResolvers())
                .filteredOn(ExceptionHandlerExceptionResolver.class::isInstance)
                .singleElement()
                .isInstanceOf(ThrownTypeFirstExceptionResolver.class);
    }
}
