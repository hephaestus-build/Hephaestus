package de.tum.cit.aet.hephaestus.agentruns.gateway;

import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import de.tum.cit.aet.hephaestus.agentruns.sandbox.claim.AgentSandboxes;
import java.util.List;
import java.util.Objects;
import org.springdoc.core.filters.OpenApiMethodFilter;
import org.springdoc.core.models.GroupedOpenApi;
import org.springdoc.core.utils.SpringDocUtils;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.objenesis.SpringObjenesis;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.RestController;

/**
 * Publishes the routes that a sandbox calls as their own description, {@code server/agent-gateway.yaml}, in the run that
 * writes the public one ({@code scripts/generate-openapi-spec.ts}).
 *
 * <p>That run has no agent runtime, so no sandbox controller is a bean in it. This configuration registers each one
 * that carries {@link SandboxRoute} without calling its constructor: springdoc reads only its mappings and types, and
 * nothing calls its routes.
 */
@Configuration(proxyBeanMethods = false)
@Profile("specs")
class AgentGatewayDescriptionConfiguration {

    static final String GROUP = "agent-gateway";

    private static final String APPLICATION = "de.tum.cit.aet.hephaestus";

    static {
        // The gateway resolves both from the credential and the run headers, which AgentGatewayContract describes.
        SpringDocUtils.getConfig().addRequestWrapperToIgnore(SandboxRun.class, AgentSandboxes.LiveSandbox.class);
    }

    @Bean
    static BeanDefinitionRegistryPostProcessor sandboxControllers() {
        return registry -> {
            var objenesis = new SpringObjenesis();
            for (Class<?> controller : controllers()) register(registry, objenesis, controller);
        };
    }

    private static <T> void register(BeanDefinitionRegistry registry, SpringObjenesis objenesis, Class<T> controller) {
        registry.registerBeanDefinition(
                controller.getName(),
                new RootBeanDefinition(controller, () -> objenesis.newInstance(controller, false)));
    }

    /** Every controller that carries {@link SandboxRoute}, whatever condition or profile would register it. */
    static List<Class<?>> controllers() {
        var scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(MetadataReader reader) {
                var annotations = reader.getAnnotationMetadata();
                return annotations.hasAnnotation(SandboxRoute.class.getName())
                        && annotations.isAnnotated(RestController.class.getName());
            }
        };
        return scanner.findCandidateComponents(APPLICATION).stream()
                .map(BeanDefinition::getBeanClassName)
                .filter(Objects::nonNull)
                .sorted()
                .<Class<?>>map(name ->
                        ClassUtils.resolveClassName(name, AgentGatewayDescriptionConfiguration.class.getClassLoader()))
                .toList();
    }

    @Bean
    GroupedOpenApi agentGateway(GatewayLimits limits) {
        return GroupedOpenApi.builder()
                .group(GROUP)
                .addOpenApiMethodFilter(method -> method.getDeclaringClass().isAnnotationPresent(SandboxRoute.class))
                .addOpenApiCustomizer(new AgentGatewayContract(controllers(), limits))
                .build();
    }

    /** The sandbox gateway is no part of the public API. */
    @Bean
    OpenApiMethodFilter publicRoutes() {
        return method -> !method.getDeclaringClass().isAnnotationPresent(SandboxRoute.class);
    }
}
