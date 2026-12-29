package de.tum.cit.aet.hephaestus.agentruns.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.agentruns.gateway.route.SandboxRoute;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelAssignmentController;
import de.tum.cit.aet.hephaestus.aimodels.config.SandboxMarkedPersonRoute;
import de.tum.cit.aet.hephaestus.aimodels.config.UnmarkedSandboxMethodRoute;
import de.tum.cit.aet.hephaestus.aimodels.proxy.LlmProxyController;
import de.tum.cit.aet.hephaestus.mentor.conversation.host.ConversationTurnController;
import de.tum.cit.aet.hephaestus.mentor.conversation.host.TurnContextController;
import de.tum.cit.aet.hephaestus.mentor.gateway.CompositionController;
import de.tum.cit.aet.hephaestus.mentor.proxy.ResultAdmissionController;
import de.tum.cit.aet.hephaestus.operations.evaluation.EvaluationController;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewSandboxController;
import de.tum.cit.aet.hephaestus.reviews.step.ReviewStepController;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.MethodIntrospector;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.util.ClassUtils;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.method.HandlerTypePredicate;

/**
 * The gateway advice answers every route a sandbox calls and no other route. It selects them without naming a
 * controller or a package, so each owner marks its own controllers with {@link SandboxRoute}.
 */
class AgentGatewayErrorsScopeTest extends BaseUnitTest {

    private static final String ROOT = "de.tum.cit.aet.hephaestus";

    /** The same selection that {@code ControllerAdviceBean} builds from the advice's attributes. */
    private static HandlerTypePredicate selection() {
        var advice = Objects.requireNonNull(
                AnnotatedElementUtils.findMergedAnnotation(AgentGatewayErrors.class, ControllerAdvice.class));
        return HandlerTypePredicate.builder()
                .basePackage(advice.basePackages())
                .basePackageClass(advice.basePackageClasses())
                .assignableType(advice.assignableTypes())
                .annotation(advice.annotations())
                .build();
    }

    /**
     * Every REST controller of the application, whatever runtime role or profile would register it. A controller can
     * carry {@code @RestController} through a composed annotation, such as {@code @WorkspaceScopedController}. The scan
     * also finds the stub controllers that other tests nest, which no server registers, so they are left out.
     */
    private static List<Class<?>> controllers() {
        var scanner = new ClassPathScanningCandidateComponentProvider(false) {
            @Override
            protected boolean isCandidateComponent(MetadataReader reader) {
                return reader.getAnnotationMetadata().isAnnotated(RestController.class.getName());
            }
        };
        return scanner.findCandidateComponents(ROOT).stream()
                .map(BeanDefinition::getBeanClassName)
                .filter(Objects::nonNull)
                .<Class<?>>map(
                        name -> ClassUtils.resolveClassName(name, AgentGatewayErrorsScopeTest.class.getClassLoader()))
                .filter(controller -> origin(controller).equals(origin(AgentRunController.class)))
                .toList();
    }

    /** The class directory or JAR that holds the type: the application's own, or the tests'. */
    private static String origin(Class<?> type) {
        return type.getProtectionDomain().getCodeSource().getLocation().toExternalForm();
    }

    /** A sandbox calls the routes under these prefixes, and no client of a person does. */
    private static boolean sandboxPath(String path) {
        return path.startsWith("/internal/agent") || path.startsWith("/internal/llm");
    }

    /** Each route of the controller: every path of its type joined with every path of each handler method. */
    private static List<String> paths(Class<?> controller) {
        var type = AnnotatedElementUtils.findMergedAnnotation(controller, RequestMapping.class);
        var prefixes = type == null ? List.<String>of() : List.of(type.path());
        Map<Method, RequestMapping> handlers =
                MethodIntrospector.selectMethods(controller, (MethodIntrospector.MetadataLookup<RequestMapping>)
                        method -> AnnotatedElementUtils.findMergedAnnotation(method, RequestMapping.class));
        return handlers.values().stream()
                .flatMap(handler -> orRoot(prefixes).stream()
                        .flatMap(prefix -> orRoot(List.of(handler.path())).stream()
                                .map(path -> prefix + (path.isEmpty() || path.startsWith("/") ? path : "/" + path))))
                .toList();
    }

    private static List<String> orRoot(List<String> paths) {
        return paths.isEmpty() ? List.of("") : paths;
    }

    /**
     * The controllers whose selection by the advice differs from whether a sandbox calls them. A controller that serves
     * a sandbox and a person both is always wrong: the advice selects a whole controller.
     */
    private static List<Class<?>> misrouted(List<Class<?>> controllers) {
        var selection = selection();
        return controllers.stream()
                .filter(controller -> {
                    var paths = paths(controller);
                    boolean sandbox = paths.stream().anyMatch(AgentGatewayErrorsScopeTest::sandboxPath);
                    boolean person = !paths.stream().allMatch(AgentGatewayErrorsScopeTest::sandboxPath);
                    return (sandbox && person) || selection.test(controller) != sandbox;
                })
                .toList();
    }

    @Test
    void shouldAnswerEverySandboxRouteAndNoOtherRoute() {
        var controllers = controllers();

        assertThat(controllers)
                .as("the scan finds the sandbox routes of every owner")
                .contains(
                        AgentRunController.class,
                        AgentNextController.class,
                        CompositionController.class,
                        ConversationTurnController.class,
                        TurnContextController.class,
                        ReviewSandboxController.class,
                        ReviewStepController.class,
                        ResultAdmissionController.class,
                        LlmProxyController.class,
                        EvaluationController.class);
        assertThat(controllers)
                .as("the scan finds a controller that is a REST controller only through a composed annotation")
                .contains(ModelAssignmentController.class);
        assertThat(misrouted(controllers)).isEmpty();
    }

    @Test
    void shouldFindAPersonsRouteThatCarriesTheSandboxMarker() {
        assertThat(misrouted(List.of(SandboxMarkedPersonRoute.class))).containsExactly(SandboxMarkedPersonRoute.class);
    }

    @Test
    void shouldFindASandboxRouteThatOnlyAHandlerMethodMaps() {
        assertThat(misrouted(List.of(UnmarkedSandboxMethodRoute.class)))
                .containsExactly(UnmarkedSandboxMethodRoute.class);
    }
}
