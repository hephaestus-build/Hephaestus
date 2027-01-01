package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaMethod;
import de.tum.cit.aet.hephaestus.ai.providers.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.ai.providers.runtime.TextCallbacks;
import de.tum.cit.aet.hephaestus.context.sync.inbox.ProviderEventConsumer;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobAspect;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.UnboundEntryPoint;
import jakarta.servlet.Filter;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.platform.commons.annotation.Testable;
import org.springframework.aop.aspectj.AspectJExpressionPointcut;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/** Discover entry points by their Spring contract and the runtime interfaces, including composed annotations. */
@Tag("architecture")
class OrganizationJobArchitectureTest extends HephaestusArchitectureTest {
    @Test
    void shouldBindAnOrganizationBeforeBackgroundWork() {
        var deliveries = new AspectJExpressionPointcut();
        deliveries.setExpression(OrganizationJobAspect.DELIVERIES);
        var violations = new TreeSet<String>();
        for (JavaClass type : classes) {
            if (type.isInterface() || type.isAnnotation() || type.isEnum()) continue;
            for (var candidate : type.getMethods()) {
                if (candidate.getName().startsWith("lambda$")) continue;
                Method method = candidate.reflect();
                if (entry(method) && !covered(method, deliveries)) violations.add(method.toString());
            }
        }
        assertThat(violations)
                .as("Bind before the first transaction or explain the installation task")
                .isEmpty();
    }

    @Test
    void shouldExerciseEntryPointsWithoutTheServiceCaller() {
        var violations = new TreeSet<String>();
        for (JavaClass type : classesWithTests) {
            if (serviceTest(type)) violations.addAll(boundCalls(type));
        }
        assertThat(violations)
                .as("Use @UnboundEntryPoint on the test or its class: %s", violations)
                .isEmpty();
    }

    private static boolean serviceTest(JavaClass type) {
        return type.isAssignableTo(BaseIntegrationTest.class)
                || type.isAssignableTo(RealAuthIntegrationTest.class)
                || type.getEnclosingClass()
                        .map(OrganizationJobArchitectureTest::serviceTest)
                        .orElse(false);
    }

    private static Set<String> boundCalls(JavaClass type) {
        var violations = new TreeSet<String>();
        Stream.concat(type.getMethodCallsFromSelf().stream(), type.getMethodReferencesFromSelf().stream())
                .filter(call -> {
                    var owner = call.getTargetOwner();
                    String name = call.getTarget().getName();
                    if ((name.equals("doFilter") || name.equals("doFilterInternal"))
                            && owner.isAssignableTo(Filter.class)) return true;
                    if (!inProduction(owner) || !owner.getName().startsWith(ArchitectureTestConstants.BASE_PACKAGE))
                        return false;
                    return call.getTarget()
                            .resolveMember()
                            .map(target -> target.reflect() instanceof Method method && independent(method))
                            .orElse(false);
                })
                .forEach(call -> checkCaller(
                        call.getOrigin(),
                        call.getTargetOwner().getSimpleName() + "."
                                + call.getTarget().getName(),
                        new HashSet<>(),
                        violations));
        return violations;
    }

    /** JUnit sees annotations on test methods and their classes, never on a helper that a test calls. */
    private static void checkCaller(JavaCodeUnit origin, String entry, Set<JavaCodeUnit> seen, Set<String> violations) {
        if (!seen.add(origin)) return;
        var type = origin.getOwner();
        if (type.isAnnotatedWith(UnboundEntryPoint.class)
                || type.getAllRawSuperclasses().stream()
                        .anyMatch(parent -> parent.isAnnotatedWith(UnboundEntryPoint.class))) return;
        if (origin instanceof JavaMethod method) {
            if (AnnotatedElementUtils.hasAnnotation(method.reflect(), Testable.class)) {
                if (method.isAnnotatedWith(UnboundEntryPoint.class)) return;
            } else if (!method.getAccessesToSelf().isEmpty()) {
                for (var caller : method.getAccessesToSelf()) checkCaller(caller.getOrigin(), entry, seen, violations);
                return;
            }
        }
        violations.add(type.getName() + "#" + origin.getName() + " calls " + entry);
    }

    private static boolean independent(Method method) {
        if (AnnotatedElementUtils.hasAnnotation(method, Scheduled.class)
                || callback(method, SessionCallbacks.class)
                || callback(method, TextCallbacks.class)) return true;
        var listener = AnnotatedElementUtils.findMergedAnnotation(method, TransactionalEventListener.class);
        if (listener != null && listener.phase() == TransactionPhase.AFTER_COMMIT) return true;
        return switch (method.getDeclaringClass().getSimpleName()) {
            case "ProviderEventReceiver" -> method.getName().equals("receive");
            case "ProviderEventConsumer" ->
                Set.of("claimAndHandle", "handle", "reap", "deleteEnded").contains(method.getName());
            case "ProviderEventClaimers" ->
                Set.of("start", "claimLoop", "reap", "deleteEnded").contains(method.getName());
            default -> false;
        };
    }

    @Test
    void shouldDetectDirectCallsHelpersAndMethodReferences() {
        assertThat(boundCalls(classesWithTests.get(BoundCaller.class))).hasSize(3);
    }

    static class BoundCaller {
        @Testable
        void direct(ProviderEventConsumer consumer) {
            consumer.claimAndHandle();
        }

        @Testable
        void indirect(ProviderEventConsumer consumer) {
            helper(consumer);
        }

        private void helper(ProviderEventConsumer consumer) {
            consumer.claimAndHandle();
        }

        @UnboundEntryPoint
        @Testable
        void unbound(ProviderEventConsumer consumer) {
            helper(consumer);
        }

        @Testable
        Runnable reference(ProviderEventConsumer consumer) {
            return consumer::reap;
        }
    }

    private static boolean entry(Method method) {
        if (AnnotatedElementUtils.hasAnnotation(method, Scheduled.class)
                || AnnotatedElementUtils.hasAnnotation(method, Async.class)
                || AnnotatedElementUtils.hasAnnotation(method, TransactionalEventListener.class)) return true;
        var event = AnnotatedElementUtils.findMergedAnnotation(method, EventListener.class);
        if (event != null
                && (Arrays.asList(event.classes()).contains(ApplicationReadyEvent.class)
                        || Arrays.asList(method.getParameterTypes()).contains(ApplicationReadyEvent.class)))
            return true;
        return callback(method, SessionCallbacks.class) || callback(method, TextCallbacks.class);
    }

    private static boolean callback(Method method, Class<?> contract) {
        return contract.isAssignableFrom(method.getDeclaringClass())
                && Arrays.stream(contract.getMethods())
                        .anyMatch(operation -> operation.getParameterCount() > 0
                                && operation.getName().equals(method.getName())
                                && Arrays.equals(operation.getParameterTypes(), method.getParameterTypes()));
    }

    private static boolean covered(Method method, AspectJExpressionPointcut deliveries) {
        var exempt = method.getAnnotation(InstallationJob.class);
        var job = method.getAnnotation(OrganizationJob.class);
        if (exempt != null) return job == null && !exempt.value().isBlank();
        var owner = method.getDeclaringClass();
        var modifiers = method.getModifiers();
        if (Modifier.isFinal(owner.getModifiers())
                || Modifier.isPrivate(modifiers)
                || Modifier.isStatic(modifiers)
                || Modifier.isFinal(modifiers)) return false;
        if (job != null)
            return job.value() == OrganizationJob.Scope.CURRENT
                    ? !AnnotatedElementUtils.hasAnnotation(method, Scheduled.class)
                    : method.getReturnType() == void.class;
        return deliveries.matches(method, owner);
    }

    @Test
    void shouldRejectAnUnboundScheduleAndAnUnboundCallback() throws NoSuchMethodException {
        var deliveries = new AspectJExpressionPointcut();
        deliveries.setExpression(OrganizationJobAspect.DELIVERIES);
        for (Method method : new Method[] {
            Unbound.class.getDeclaredMethod("tick"),
            Unbound.class.getDeclaredMethod("ended", String.class, String.class, String.class)
        }) {
            assertThat(entry(method)).isTrue();
            assertThat(covered(method, deliveries)).isFalse();
        }
    }

    abstract static class Unbound implements TextCallbacks {
        @Scheduled(fixedDelay = 1000)
        void tick() {}

        @Override
        public abstract void ended(String run, @Nullable String answer, @Nullable String reason);
    }
}
