package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.domain.AccessTarget;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaConstructor;
import org.junit.jupiter.api.Test;

/**
 * The model gateway's authorization trusts any principal that is a {@code ProxyIdentity} in a
 * {@code JobTokenAuthentication}. Only {@code JobTokenAuthenticationProvider} creates them, after it verifies the token
 * or the sandbox run. The rule reads every access, a method reference included, so a new constructor, factory or
 * subclass in any other class fails it, whatever its visibility.
 */
class GatewayPrincipalCreationArchTest extends HephaestusArchitectureTest {

    private static final String IDENTITY = "de.tum.cit.aet.hephaestus.aimodels.agent.proxy.ProxyIdentity";
    private static final String CALLER = "de.tum.cit.aet.hephaestus.agentruns.proxy.GatewayCaller";
    private static final String AUTHENTICATION =
            "de.tum.cit.aet.hephaestus.aimodels.agent.proxy.JobTokenAuthentication";
    private static final String PROVIDER =
            "de.tum.cit.aet.hephaestus.aimodels.agent.proxy.JobTokenAuthenticationProvider";

    @Test
    void shouldLetOnlyTheProviderCreateTheGatewaysPrincipal() {
        noClasses()
                .that()
                .doNotHaveFullyQualifiedName(PROVIDER)
                .and()
                .doNotHaveFullyQualifiedName(IDENTITY)
                .should()
                .accessTargetWhere(describe(
                        "creates a ProxyIdentity or a JobTokenAuthentication",
                        (JavaAccess<?> access) -> access.getTarget() instanceof AccessTarget.CodeUnitAccessTarget target
                                && creates(target)))
                .because("the gateway authorizes any such principal without checking its token again")
                .check(classes);
    }

    @Test
    void shouldLetOnlyTheGatewaysIdentityBeAGatewayCaller() {
        classes()
                .that()
                .areAssignableTo(CALLER)
                .and()
                .doNotHaveFullyQualifiedName(CALLER)
                .should()
                .haveFullyQualifiedName(IDENTITY)
                .because("a route of the gateway trusts any such principal without checking its token again")
                .check(classes);
    }

    private static boolean creates(AccessTarget.CodeUnitAccessTarget target) {
        String owner = target.getOwner().getName();
        boolean constructor = target.getName().equals(JavaConstructor.CONSTRUCTOR_NAME);
        return (owner.equals(AUTHENTICATION) && constructor)
                || (owner.equals(IDENTITY)
                        && (constructor || target.getRawReturnType().getName().equals(IDENTITY)));
    }
}
