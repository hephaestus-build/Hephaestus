package de.tum.cit.aet.hephaestus.platform.runtime;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;

/**
 * Registers a bean only on a server that has an agent runtime ({@link RuntimeRole#hasAgentRuntime}). A bean that calls
 * the runtime carries it. The address is no role flag: a server without it starts, and starts no review.
 */
@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Conditional(ConditionalOnAgentRuntime.HasAgentRuntime.class)
public @interface ConditionalOnAgentRuntime {

    final class HasAgentRuntime implements Condition {

        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            return RuntimeRole.hasAgentRuntime(context.getEnvironment());
        }
    }
}
