package de.tum.cit.aet.hephaestus.accounts.signin.stepup;

import de.tum.cit.aet.hephaestus.accounts.account.access.RequiresRecentSignIn;
import de.tum.cit.aet.hephaestus.platform.audit.AuditLedger;
import de.tum.cit.aet.hephaestus.platform.audit.Audited;
import de.tum.cit.aet.hephaestus.platform.audit.auth.AuthEvent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.lang.reflect.Method;
import org.aopalliance.intercept.MethodInvocation;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.Advisor;
import org.springframework.aop.support.annotation.AnnotationMatchingPointcut;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Role;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.method.AuthorizationInterceptorsOrder;
import org.springframework.security.authorization.method.AuthorizationManagerBeforeMethodInterceptor;
import org.springframework.security.core.Authentication;

/**
 * Enforces {@link RequiresRecentSignIn} through Spring Security's method-security pipeline, so the
 * requirement is declared on the handler rather than called for by hand in each service.
 *
 * <p>Ordered after {@code @PreAuthorize} so a caller who is not an instance admin is refused as
 * forbidden rather than invited to confirm access — and so the refusal we do record is always one an
 * administrator actually hit.
 */
@ConditionalOnServerRole
@Configuration(proxyBeanMethods = false)
public class RecentSignInAuthorizationConfig {

    /**
     * Static so the advisor is available while the AOP infrastructure is built; the policy is resolved
     * per invocation through the provider, which keeps that early wiring from pulling the auth module's
     * beans up with it.
     */
    @Bean
    @Role(BeanDefinition.ROLE_INFRASTRUCTURE)
    static Advisor recentSignInAuthorizationAdvisor(ObjectProvider<RecentSignInPolicy> policy) {
        AuthorizationManager<MethodInvocation> manager = (authentication, invocation) -> {
            if (requiresSignIn(invocation)) {
                Authentication current = authentication.get();
                policy.getObject().require(current, auditType(invocation), actingAccountId(current));
            }
            return new AuthorizationDecision(true);
        };
        AuthorizationManagerBeforeMethodInterceptor interceptor = new AuthorizationManagerBeforeMethodInterceptor(
                new AnnotationMatchingPointcut(null, RequiresRecentSignIn.class, true), manager);
        interceptor.setOrder(AuthorizationInterceptorsOrder.PRE_AUTHORIZE.getOrder() + 2);
        return interceptor;
    }

    private static boolean requiresSignIn(MethodInvocation invocation) {
        RequiresRecentSignIn declared =
                AnnotatedElementUtils.findMergedAnnotation(invocation.getMethod(), RequiresRecentSignIn.class);
        if (declared == null) return true;
        return switch (declared.value()) {
            case EVERY_CALL -> true;
            // Only the membership service knows the current role under lock.
            case OWNER_CHANGE -> false;
            case INLINE_CREDENTIAL -> {
                for (Object argument : invocation.getArguments()) {
                    if (argument instanceof RequiresRecentSignIn.OptionalCredential request) {
                        yield request.suppliesCredential();
                    }
                }
                // A missing request must not silently disable the gate.
                yield true;
            }
        };
    }

    /**
     * The event type the handler already declares for its audit row. Keeping one declaration means a
     * refused attempt and a completed action can never be filed under different names.
     */
    private static AuthEvent.EventType auditType(MethodInvocation invocation) {
        Method method = invocation.getMethod();
        RequiresRecentSignIn declared = AnnotatedElementUtils.findMergedAnnotation(method, RequiresRecentSignIn.class);
        if (declared != null && !declared.refusal().isEmpty()) {
            return AuthEvent.EventType.valueOf(declared.refusal());
        }
        Audited audited = AnnotatedElementUtils.findMergedAnnotation(method, Audited.class);
        if (audited == null || audited.ledger() != AuditLedger.AUTH_EVENT) {
            throw new IllegalStateException("@RequiresRecentSignIn needs @Audited(ledger = AUTH_EVENT) on "
                    + method.getDeclaringClass().getSimpleName() + "." + method.getName());
        }
        return AuthEvent.EventType.valueOf(audited.type());
    }

    /** The JWT's {@code sub} is the account id; anything else means no account to name on the trail. */
    @Nullable
    private static Long actingAccountId(@Nullable Authentication authentication) {
        if (authentication == null) {
            return null;
        }
        try {
            return Long.valueOf(authentication.getName());
        } catch (NumberFormatException | NullPointerException e) {
            return null;
        }
    }
}
