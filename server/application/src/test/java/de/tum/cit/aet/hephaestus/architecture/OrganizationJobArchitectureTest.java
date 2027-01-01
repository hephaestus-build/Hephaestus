package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.ai.runtime.SessionCallbacks;
import de.tum.cit.aet.hephaestus.ai.runtime.TextCallbacks;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobAspect;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.TreeSet;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.aop.aspectj.AspectJExpressionPointcut;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.Scheduled;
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
