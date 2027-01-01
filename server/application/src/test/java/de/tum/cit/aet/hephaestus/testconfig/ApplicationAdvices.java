package de.tum.cit.aet.hephaestus.testconfig;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventLogger;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedWebMvcConfiguration;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.mock.web.MockServletContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.method.support.HandlerMethodArgumentResolver;
import org.springframework.web.servlet.config.annotation.DelegatingWebMvcConfiguration;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver;

/**
 * Answers a controller's exceptions with every advice of the application and with the resolver that the application
 * registers. A test that names one advice cannot see another advice answer first.
 */
public final class ApplicationAdvices {

    private ApplicationAdvices() {}

    // Not @Configuration: the component scan of the application would register every controller a second time.
    @TestConfiguration
    static class Web extends DelegatingWebMvcConfiguration {
        @Override
        protected ExceptionHandlerExceptionResolver createExceptionHandlerExceptionResolver() {
            return new WorkspaceScopedWebMvcConfiguration(Optional.empty()).getExceptionHandlerExceptionResolver();
        }
    }

    /** @param argument resolves a parameter that a filter or a resolver of the application fills, or {@code null} */
    public static MockMvc mvc(@Nullable HandlerMethodArgumentResolver argument, Object... controllers) {
        var context = new AnnotationConfigWebApplicationContext();
        context.setServletContext(new MockServletContext());
        context.register(Web.class);
        context.addBeanFactoryPostProcessor(factory -> {
            factory.registerSingleton("audit", mock(AuthEventLogger.class));
            factory.registerSingleton("meters", new SimpleMeterRegistry());
            factory.registerSingleton("clock", Clock.systemUTC());
            if (argument != null)
                factory.registerSingleton("argument", new WebMvcConfigurer() {
                    @Override
                    public void addArgumentResolvers(List<HandlerMethodArgumentResolver> resolvers) {
                        resolvers.add(argument);
                    }
                });
            for (var controller : controllers)
                factory.registerSingleton(controller.getClass().getName(), controller);
            for (var advice : ApplicationClasses.annotatedWith(ControllerAdvice.class))
                ((BeanDefinitionRegistry) factory)
                        .registerBeanDefinition(advice.getName(), new RootBeanDefinition(advice));
        });
        context.refresh();
        return MockMvcBuilders.webAppContextSetup(context).build();
    }
}
