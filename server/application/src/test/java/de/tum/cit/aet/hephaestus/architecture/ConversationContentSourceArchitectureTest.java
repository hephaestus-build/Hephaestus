package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.lang.ArchRule;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ContentSource;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest.Sources;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

/**
 * Architecture rules pinning the placement of {@link Transactional @Transactional} on every
 * {@code *ContentSource} in {@code ..agent.context.providers.conversation..} (matched by name pattern,
 * so the rule cannot drift as providers are added).
 *
 * <p><b>The bug shape this guards against:</b> Spring AOP intercepts {@code @Transactional} via
 * the bean proxy. A class's own {@code this.method(...)} call bypasses the proxy entirely, so an
 * annotation on a helper that is only ever invoked through a self-call is silently dropped
 * (Spring docs: <i>"Calling a method on the proxy from within the target object will not be
 * intercepted"</i>). Combined with {@code spring.jpa.open-in-view=false}, the annotation looks
 * load-bearing in the code but actually does nothing.
 *
 * <p>{@code @Transactional(readOnly = true)} therefore belongs on {@code contribute(...)} — the
 * external entry point {@code WorkspaceContextBuilder} calls through the proxy — never on the
 * helper {@code buildPayload(...)}. These rules pin that placement so a refactor that moves the
 * annotation onto the helper fails at architecture-test time instead of at runtime via
 * {@code LazyInitializationException} on the SSE wire.
 */
class ConversationContentSourceArchitectureTest extends HephaestusArchitectureTest {

    private static final String CONVERSATION_PROVIDERS_PACKAGE = "..mentor.context.providers.conversation..";

    @Test
    void contributeIsTransactional() {
        ArchRule rule = methods()
                .that()
                .areDeclaredInClassesThat()
                .resideInAPackage(CONVERSATION_PROVIDERS_PACKAGE)
                .and()
                .areDeclaredInClassesThat()
                .haveSimpleNameEndingWith("ContentSource")
                .and()
                .haveName("contribute")
                .should()
                .beAnnotatedWith(Transactional.class)
                .because("contribute() is the external entry point WorkspaceContextBuilder calls through the "
                        + "Spring proxy. Removing @Transactional from here OR moving it to a helper would "
                        + "silently drop the tx (self-invocation bypasses the proxy) and re-introduce a "
                        + "LazyInitializationException risk on the SSE wire.");
        rule.check(classes);
    }

    @Test
    void buildPayloadIsNotTransactional() {
        ArchRule rule = noMethods()
                .that()
                .areDeclaredInClassesThat()
                .resideInAPackage(CONVERSATION_PROVIDERS_PACKAGE)
                .and()
                .areDeclaredInClassesThat()
                .haveSimpleNameEndingWith("ContentSource")
                .and()
                .haveName("buildPayload")
                .should()
                .beAnnotatedWith(Transactional.class)
                .because("buildPayload() is only ever invoked via this.buildPayload(...) from contribute(). "
                        + "Spring AOP cannot intercept self-invocations, so @Transactional here is silently "
                        + "dropped — the comment lies about the safety net. Annotation belongs on contribute().");
        rule.check(classes);
    }

    /**
     * An erasure takes the answers that read a person's work by what their attempts recorded, and an attempt records what
     * its content sources name. A source outside this set that names nothing would leave the person's words in answers.
     */
    @Test
    void everyContentSourceWithTheWorkOfOthersNamesWhatItHolds() {
        var silent = classes.stream()
                .filter(type -> type.isAssignableTo(ContentSource.class) && !type.isInterface())
                .filter(type -> type.getAccessesFromSelf().stream()
                        .noneMatch(ConversationContentSourceArchitectureTest::namesASource))
                .map(JavaClass::getSimpleName);
        assertThat(silent)
                .as("content sources that name nothing: they hold only the catalog's or the developer's own data")
                .containsExactlyInAnyOrder(
                        "PracticeCatalogContentSource", "PracticeProfileContentSource", "UserContentSource");
    }

    /** A call of {@code Sources}, except the question which surfaces the turn reads, or of the shared SCM helpers. */
    private static boolean namesASource(JavaAccess<?> access) {
        String target = access.getTarget().getName();
        return access.getTargetOwner().isEquivalentTo(Sources.class)
                ? !target.equals("everySurface")
                : access.getTargetOwner().getSimpleName().equals("ScmContextJson") && target.startsWith("nameItem");
    }
}
