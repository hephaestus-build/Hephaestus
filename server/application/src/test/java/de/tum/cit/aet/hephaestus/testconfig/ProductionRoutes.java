package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceScopedWebMvcConfiguration;
import de.tum.cit.aet.hephaestus.platform.web.RequestRoutes;
import java.util.Optional;
import org.springframework.mock.web.MockServletContext;
import org.springframework.objenesis.SpringObjenesis;
import org.springframework.stereotype.Controller;
import org.springframework.web.context.support.GenericWebApplicationContext;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/**
 * The routes of every controller of the application, whatever runtime role or profile would register it, for a unit test
 * of a filter that asks {@link RequestRoutes}. The controllers are mapped as in production, but no constructor runs.
 */
public final class ProductionRoutes {

    private ProductionRoutes() {}

    public static RequestRoutes create() {
        var context = new GenericWebApplicationContext(new MockServletContext());
        var objenesis = new SpringObjenesis();
        ApplicationClasses.annotatedWith(Controller.class).forEach(type -> register(context, objenesis, type));
        context.registerBean(
                "requestMappingHandlerMapping",
                RequestMappingHandlerMapping.class,
                () -> new WorkspaceScopedWebMvcConfiguration(Optional.empty()).getRequestMappingHandlerMapping());
        context.refresh();
        return new RequestRoutes(context.getBeanProvider(RequestMappingHandlerMapping.class));
    }

    private static <T> void register(GenericWebApplicationContext context, SpringObjenesis objenesis, Class<T> type) {
        context.registerBean(
                type.getName(), type, () -> objenesis.newInstance(type), definition -> definition.setLazyInit(true));
    }
}
