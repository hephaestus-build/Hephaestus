package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideOutsideOfPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.AGENT_CODE;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaFieldAccess;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.junit.jupiter.api.Test;

/**
 * Architectural fitness functions for the unified integration framework boundary.
 *
 * <p>Each rule encodes an invariant whose violation has bitten this repo before — or
 * would silently re-introduce the per-vendor coupling the unification fixed:
 * <ul>
 *   <li>{@link #spiHasNoVendorSdkDependencies} — no port that providers share imports a vendor SDK. {@code
 *       context.integrations.slack.connections} publishes Slack's own calls to the Slack code of the other modules, so they name
 *       the methods of its SDK, and nothing that builds a client.
 *   <li>{@link #agentDoesNotReadProviderConstants} — agent/** must dispatch via the SPI
 *       registry (a {@code Map<IntegrationKind, …Channel>} keyed by {@code channel.kind()}),
 *       never by naming a concrete constant ({@code IntegrationKind.GITHUB} /
 *       {@code GITLAB} / {@code SLACK}), and must never reach for the legacy
 *       {@code IdentityProviderType} enum at all. The delivery classes
 *       {@code DiffNotePoster}, {@code PullRequestCommentPoster}, {@code FeedbackDeliveryService}
 *       must not branch on the provider.
 * </ul>
 */
class IntegrationSpiBoundariesTest extends HephaestusArchitectureTest {

    private static final String INTEGRATION_KIND_FQN =
            "de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind";
    private static final String GIT_PROVIDER_TYPE_FQN =
            "de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType";

    @Test
    void spiHasNoVendorSdkDependencies() {
        String slack = "..context.integrations.slack.connections";
        noClasses()
                .that(PublishedTypes.PORTS)
                .and()
                .resideOutsideOfPackage(slack)
                .should()
                .dependOnClassesThat()
                .resideInAPackage("com.slack..")
                .because("The unified SPI must remain vendor-neutral. Vendor SDK types belong in "
                        + "the adapter of the provider, never on a port that providers share.")
                .check(classes);
        noClasses()
                .that(PublishedTypes.PORTS)
                .and()
                .resideInAPackage(slack)
                .should()
                .dependOnClassesThat(
                        resideInAPackage("com.slack..").and(resideOutsideOfPackage("com.slack.api.methods..")))
                .because("The port of Slack hands out the methods of a call, and nothing that builds a client.")
                .check(classes);
    }

    /**
     * The load-bearing invariant.
     *
     * <p>Agent-side code must dispatch on the provider through the SPI <em>registry</em>
     * ({@code Map<IntegrationKind, …Channel>} populated from Spring beans and looked up by
     * {@code channel.kind()}), never by naming a concrete constant. Reading
     * {@code IntegrationKind.GITHUB} / {@code GITLAB} / {@code SLACK} <em>is</em> the
     * "branch on provider" smell: it bakes one vendor's behaviour into vendor-neutral
     * orchestration. Using {@code IntegrationKind} purely as a {@code Map} key <em>type</em>
     * or a {@code Class} literal ({@code new HashMap<>()}) is fine — those
     * are not constant reads, so this condition leaves them alone.
     *
     * <p>The check is structural, not name-based: it inspects every field access from each
     * class that ran as agent code and fails on any read of an {@code IntegrationKind} constant.
     * There are no exemptions: every agent/** class must resolve its kind from context (the
     * event it consumes, or {@code ActiveConnections.findActive}) rather than
     * naming a constant.
     */
    @Test
    void agentDoesNotReadProviderConstants() {
        ArchRule rule = classes()
                .that()
                .resideInAnyPackage(AGENT_CODE)
                .or()
                .resideInAnyPackage(BASE_PACKAGE + ".reviews..", BASE_PACKAGE + ".evaluation..")
                // Checks both types: no constant reads of IntegrationKind, and no dependency at all
                // on the legacy IdentityProviderType (whose only legitimate agent-side use would itself be a
                // branch-on-provider). Reading a IdentityProviderType constant is caught by the same
                // constant-read condition; depending on the type in any other way is caught explicitly.
                .should(notReadConstantsOf(INTEGRATION_KIND_FQN)
                        .and(notReadConstantsOf(GIT_PROVIDER_TYPE_FQN))
                        .and(notDependOnClass(GIT_PROVIDER_TYPE_FQN)))
                .because("agent/** dispatches on the provider via the SPI registry "
                        + "(Map<IntegrationKind, …Channel> keyed by channel.kind()). Reading a concrete "
                        + "IntegrationKind constant (GITHUB/GITLAB/SLACK) — or touching the legacy "
                        + "IdentityProviderType enum at all — is the branch-on-provider smell; push the "
                        + "behaviour into the per-kind SPI adapter instead.");
        rule.check(classes);
    }

    /**
     * Fails a class that reads any constant of the given type. A constant access is a
     * field access whose target is owned by the type and is a static field of the type's own type
     * — which excludes {@code .class} literals and use of the type merely as a generic type
     * parameter.
     */
    private static ArchCondition<JavaClass> notReadConstantsOf(String typeName) {
        return new ArchCondition<>("not read a " + typeName + " constant") {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                for (JavaFieldAccess access : javaClass.getFieldAccessesFromSelf()) {
                    var target = access.getTarget();
                    boolean ownedByType = target.getOwner().getFullName().equals(typeName);
                    boolean isConstant = target.resolveMember()
                            .map(field -> field.getModifiers().contains(JavaModifier.STATIC)
                                    && field.getRawType().getFullName().equals(typeName))
                            // Unresolved member but owned by the type and same-typed: treat as a constant.
                            .orElse(ownedByType
                                    && target.getRawType().getFullName().equals(typeName));
                    if (ownedByType && isConstant) {
                        events.add(SimpleConditionEvent.violated(
                                javaClass,
                                String.format(
                                        "%s reads constant %s.%s at %s — branch-on-provider smell; "
                                                + "dispatch via the SPI registry (Map keyed by channel.kind()) instead",
                                        javaClass.getSimpleName(),
                                        target.getOwner().getSimpleName(),
                                        target.getName(),
                                        access.getSourceCodeLocation())));
                    }
                }
            }
        };
    }

    /**
     * Fails a class that has any direct dependency on the named class — extends/implements, field,
     * parameter, return type, local variable, annotation, or call target. Used to forbid the legacy
     * {@code IdentityProviderType} from agent/** entirely, not just its constant reads.
     */
    private static ArchCondition<JavaClass> notDependOnClass(String fqn) {
        return new ArchCondition<>("not depend on " + fqn) {
            @Override
            public void check(JavaClass javaClass, ConditionEvents events) {
                for (Dependency dependency : javaClass.getDirectDependenciesFromSelf()) {
                    if (dependency.getTargetClass().getFullName().equals(fqn)) {
                        events.add(SimpleConditionEvent.violated(
                                javaClass,
                                String.format(
                                        "%s depends on %s at %s — agent/** must dispatch by IntegrationKind "
                                                + "via the SPI registry, never the legacy IdentityProviderType",
                                        javaClass.getSimpleName(), fqn, dependency.getSourceCodeLocation())));
                    }
                }
            }
        };
    }
}
