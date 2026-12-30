package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Structural invariants of the Outline footprint — the module plus its agent-side outposts — that a careless
 * commit would otherwise break silently. Sibling of {@link SlackIntegrationArchitectureTest}, holding Outline to
 * the same bar: controllers are workspace-scoped, repository finders carry the workspace predicate, and a class
 * whose name promises a stereotype actually carries it.
 */
class OutlineIntegrationArchitectureTest extends HephaestusArchitectureTest {

    private static final String OUTLINE = "de.tum.cit.aet.hephaestus..outline..";

    /** The Outline code of every owner. */
    private static final DescribedPredicate<JavaClass> OUTLINE_FOOTPRINT = DescribedPredicate.describe(
            "belong to the Outline footprint",
            javaClass -> javaClass.getPackageName().contains(".outline"));

    @Test
    @DisplayName("every Outline REST controller is workspace-scoped or a hidden webhook receiver")
    void outlineControllersAreWorkspaceScopedOrHiddenReceivers() {
        // Meta-annotation aware: @WorkspaceScopedController IS the @RestController meta-annotation, and a
        // controller must still be caught if it is ever swapped for a bare @RestController.
        classes()
                .that()
                .resideInAPackage(OUTLINE)
                .and()
                .areMetaAnnotatedWith("org.springframework.web.bind.annotation.RestController")
                .should(new ArchCondition<>("be @WorkspaceScopedController or @Hidden") {
                    @Override
                    public void check(JavaClass javaClass, ConditionEvents events) {
                        boolean workspaceScoped = javaClass.isAnnotatedWith(
                                "de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController");
                        boolean hiddenReceiver = javaClass.isAnnotatedWith("io.swagger.v3.oas.annotations.Hidden");
                        if (!workspaceScoped && !hiddenReceiver) {
                            events.add(SimpleConditionEvent.violated(
                                    javaClass,
                                    javaClass.getName()
                                            + " is an Outline @RestController that is neither @WorkspaceScopedController"
                                            + " nor an @Hidden webhook receiver"));
                        }
                    }
                })
                .check(classes);
    }

    @Test
    @DisplayName("Outline repository finders carry the workspace predicate in their signature")
    void outlineRepositoryFindersAreWorkspaceScopedAtCompileTime() {
        classes()
                .that()
                .resideInAPackage("de.tum.cit.aet.hephaestus.work.integrations.outline.domain..")
                .and()
                .areInterfaces()
                .and()
                .haveSimpleNameEndingWith("Repository")
                .should(new ArchCondition<>("declare only workspace-scoped finders") {
                    @Override
                    public void check(JavaClass javaClass, ConditionEvents events) {
                        for (JavaMethod method : javaClass.getMethods()) {
                            if (!method.getOwner().equals(javaClass)) {
                                continue;
                            }
                            String name = method.getName();
                            if (!name.matches("(find|count|delete|exists).*")) {
                                continue;
                            }
                            boolean scoped = nameCarriesWorkspaceParam(method);
                            if (!scoped) {
                                events.add(SimpleConditionEvent.violated(
                                        method,
                                        javaClass.getSimpleName() + "." + name + " has no workspaceId parameter"));
                            }
                        }
                    }
                })
                .check(classes);
    }

    /**
     * A finder counts as workspace-scoped when its derived-query name references WorkspaceId or its (annotated)
     * parameter list contains a workspaceId. Spring Data derived names make the name check the reliable signal;
     * {@code @Param}-annotated native/JPQL methods are covered by the parameter scan.
     */
    private static boolean nameCarriesWorkspaceParam(JavaMethod method) {
        // "ByWorkspaceId" (not bare "WorkspaceId"), so a read across workspaces such as
        // findDistinctWorkspaceIds does not count as scoped.
        if (method.getName().contains("ByWorkspaceId")) {
            return true;
        }
        return method.getParameters().stream()
                .anyMatch(p -> p.getAnnotations().stream()
                        .anyMatch(
                                a -> a.getRawType().getName().equals("org.springframework.data.repository.query.Param")
                                        && a.get("value")
                                                .map(v -> "workspaceId".equals(v))
                                                .orElse(false)));
    }

    @Test
    @DisplayName("the workspace-scope detector accepts scoped shapes and rejects an unscoped read")
    void workspaceScopeDetectorSelfTest() {
        // The rule above delegates to nameCarriesWorkspaceParam; if that helper rotted (e.g. the @Param annotation
        // lookup broke), every finder would count as unscoped. This pins both scoped shapes (derived name + @Param) and
        // the negative
        // on the live class graph.
        JavaClass documentRepo = classes.stream()
                .filter(c -> c.getSimpleName().equals("OutlineDocumentRepository"))
                .findFirst()
                .orElseThrow();
        JavaClass collectionRepo = classes.stream()
                .filter(c -> c.getSimpleName().equals("OutlineCollectionRepository"))
                .findFirst()
                .orElseThrow();
        JavaMethod scopedDerived = documentRepo.getMethods().stream()
                .filter(m -> m.getName().equals("findByWorkspaceIdAndConnectionIdAndDocumentId"))
                .findFirst()
                .orElseThrow();
        JavaMethod scopedByParamAnnotation = collectionRepo.getMethods().stream()
                .filter(m -> m.getName().equals("findForSync"))
                .findFirst()
                .orElseThrow();
        JavaMethod unscoped = collectionRepo.getAllMethods().stream()
                .filter(m -> m.getName().equals("findById"))
                .findFirst()
                .orElseThrow();
        assertThat(nameCarriesWorkspaceParam(scopedDerived)).isTrue();
        assertThat(nameCarriesWorkspaceParam(scopedByParamAnnotation)).isTrue();
        assertThat(nameCarriesWorkspaceParam(unscoped)).isFalse();
    }

    /**
     * Directional stereotype-suffix discipline: a name that PROMISES a stereotype must not lie about it.
     *
     * <p>Deliberately NOT the reverse direction ("every {@code @Service} must be named {@code *Service}"): the
     * footprint has a legitimate "zoo" of {@code @Component} names by role — {@code *Scheduler}, {@code *Projector},
     * {@code *Resolver}, {@code *Registrar}, {@code *Verifier}, {@code *Handler}, {@code *Source}, … — and forcing
     * all of them into one suffix would be a mass rename with no correctness payoff. What matters is that
     * {@code *Service}/{@code *Repository}/{@code *Controller} — names that make a concrete stereotype promise to
     * a reader — keep that promise. Mirrors the Slack rule; Outline starts with an empty exception list.
     */
    @Test
    @DisplayName("*Service/*Repository/*Controller names keep their stereotype promise")
    void outlineServiceNamesAreServices() {
        classes()
                .that(OUTLINE_FOOTPRINT)
                .and()
                .haveSimpleNameEndingWith("Service")
                .should(new ArchCondition<>("be annotated @Service (or be an interface)") {
                    @Override
                    public void check(JavaClass javaClass, ConditionEvents events) {
                        boolean isService = javaClass.isAnnotatedWith("org.springframework.stereotype.Service");
                        if (!isService && !javaClass.isInterface()) {
                            events.add(SimpleConditionEvent.violated(
                                    javaClass,
                                    javaClass.getName() + " is named *Service but is not annotated @Service"));
                        }
                    }
                })
                .check(classes);

        classes()
                .that(OUTLINE_FOOTPRINT)
                .and()
                .haveSimpleNameEndingWith("Repository")
                .should(
                        new ArchCondition<>(
                                "be an interface extending org.springframework.data.repository.Repository") {
                            @Override
                            public void check(JavaClass javaClass, ConditionEvents events) {
                                boolean isRepositoryInterface = javaClass.isInterface()
                                        && javaClass.isAssignableTo("org.springframework.data.repository.Repository");
                                if (!isRepositoryInterface) {
                                    events.add(
                                            SimpleConditionEvent.violated(
                                                    javaClass,
                                                    javaClass.getName()
                                                            + " is named *Repository but is not an interface extending Repository"));
                                }
                            }
                        })
                .check(classes);

        classes()
                .that(OUTLINE_FOOTPRINT)
                .and()
                .haveSimpleNameEndingWith("Controller")
                .and()
                // an abstract *Controller base (shared plumbing for concrete controllers) makes no runtime promise
                .doNotHaveModifier(JavaModifier.ABSTRACT)
                .should(new ArchCondition<>("be @RestController, directly or via a meta-annotation") {
                    @Override
                    public void check(JavaClass javaClass, ConditionEvents events) {
                        boolean isRestController =
                                javaClass.isMetaAnnotatedWith("org.springframework.web.bind.annotation.RestController");
                        if (!isRestController) {
                            events.add(SimpleConditionEvent.violated(
                                    javaClass,
                                    javaClass.getName() + " is named *Controller but is not @RestController"));
                        }
                    }
                })
                .check(classes);
    }
}
