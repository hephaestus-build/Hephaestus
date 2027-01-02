package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import de.tum.cit.aet.hephaestus.accounts.account.access.AdminAccess;
import de.tum.cit.aet.hephaestus.accounts.account.access.EarlierPasskeyCheckSuffices;
import de.tum.cit.aet.hephaestus.accounts.account.access.RequireInstanceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceCreation;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceOwner;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.NewWorkspaces;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.reflect.AnnotatedElement;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.security.access.prepost.PreAuthorize;

class AdminPasskeyScopeArchitectureTest extends HephaestusArchitectureTest {

    // Administrative access is declared only through the composed annotations, which carry their
    // assurance scope. A direct declaration must be one of these exact non-administrative
    // expressions, so the rule never interprets an expression.
    private static final Set<String> NON_ADMINISTRATIVE_EXPRESSIONS = Set.of(
            "permitAll()",
            "isAuthenticated()",
            "@workspaceSecure.isMember()",
            "@workspaceSecure.isMemberWithoutElevation()",
            "isAuthenticated() && @workspaceSecure.isMember()");

    @Test
    void shouldCarryAssuranceScopeWhenAnAnnotationComposesAdministrativeAccess() {
        assertThat(scope(RequireInstanceAdmin.class)).isEqualTo(AdminAccess.Scope.INSTANCE);
        assertThat(scope(RequireAtLeastWorkspaceAdmin.class)).isEqualTo(AdminAccess.Scope.WORKSPACE);
        assertThat(scope(RequireWorkspaceAdminMembership.class)).isEqualTo(AdminAccess.Scope.WORKSPACE);
        assertThat(scope(RequireWorkspaceOwner.class)).isEqualTo(AdminAccess.Scope.WORKSPACE);
    }

    @Test
    void shouldUseScopedAnnotationsWhenAHandlerDeclaresAuthorizationDirectly() {
        Map<String, String> unscoped = new TreeMap<>();
        classes.stream()
                .map(JavaClass::reflect)
                .filter(type -> !type.isAnnotation())
                .flatMap(type ->
                        Stream.concat(Stream.<AnnotatedElement>of(type), Arrays.stream(type.getDeclaredMethods())))
                .filter(element -> element.isAnnotationPresent(PreAuthorize.class))
                .filter(element -> AnnotatedElementUtils.findMergedAnnotation(element, AdminAccess.class) == null)
                .forEach(element -> unscoped.put(
                        element.toString(),
                        Objects.requireNonNull(element.getAnnotation(PreAuthorize.class))
                                .value()));

        assertThat(unscoped).isNotEmpty();
        assertThat(unscoped)
                .as("Declare administrative access with @RequireInstanceAdmin, @RequireAtLeastWorkspaceAdmin"
                        + " or @RequireWorkspaceOwner")
                .allSatisfy((element, expression) ->
                        assertThat(NON_ADMINISTRATIVE_EXPRESSIONS).contains(expression));
    }

    /**
     * The rule above reads direct declarations, so a composed annotation must show here that it has a scope.
     * {@link RequireWorkspaceCreation} has none: under the self-service policy, creation is not administrative.
     */
    @Test
    void shouldCarryAssuranceScopeOnEveryComposedAnnotationExceptWorkspaceCreation() {
        assertThat(composedWithoutScope(classes))
                .as("Declare the scope of the administrative access with @AdminAccess")
                .containsExactly(RequireWorkspaceCreation.class);
    }

    @Test
    void shouldFindAComposedAnnotationWithoutAScope() {
        assertThat(composedWithoutScope(new ClassFileImporter()
                        .importClasses(Unscoped.class, UnscopedThroughAnother.class, RequireInstanceAdmin.class)))
                .containsExactlyInAnyOrder(Unscoped.class, UnscopedThroughAnother.class);
    }

    /** The annotation has no scope, so only this call asks for the passkey that the creation policy needs. */
    @Test
    void shouldAskForTheCreationPasskeyInEveryHandlerThatCreatesAWorkspace() {
        assertThat(creationHandlers(classes)).isNotEmpty();
        assertThat(creationHandlers(classes).filter(handler -> !asksForCreationPasskey(handler)))
                .as("Call NewWorkspaces.requireCreationPasskey() in the handler")
                .isEmpty();
    }

    @Test
    void shouldFindACreationHandlerThatAsksForNoPasskey() {
        var fixtures = new ClassFileImporter().importClasses(CreationHandlers.class);

        assertThat(creationHandlers(fixtures).filter(handler -> !asksForCreationPasskey(handler)))
                .extracting(JavaMethod::getName)
                .containsExactly("asksForNoPasskey");
    }

    private static Stream<Class<?>> composedWithoutScope(JavaClasses types) {
        return types.stream()
                .<Class<?>>map(JavaClass::reflect)
                .filter(Class::isAnnotation)
                .filter(type -> AnnotatedElementUtils.hasAnnotation(type, PreAuthorize.class))
                .filter(type -> AnnotatedElementUtils.findMergedAnnotation(type, AdminAccess.class) == null);
    }

    private static Stream<JavaMethod> creationHandlers(JavaClasses types) {
        return types.stream()
                .flatMap(type -> type.getMethods().stream())
                .filter(method -> method.isAnnotatedWith(RequireWorkspaceCreation.class));
    }

    private static boolean asksForCreationPasskey(JavaMethod handler) {
        return handler.getMethodCallsFromSelf().stream()
                .anyMatch(call -> call.getTargetOwner().isEquivalentTo(NewWorkspaces.class)
                        && call.getName().equals("requireCreationPasskey"));
    }

    @Retention(RetentionPolicy.RUNTIME)
    @PreAuthorize("hasAuthority('app_admin')")
    @interface Unscoped {}

    @Retention(RetentionPolicy.RUNTIME)
    @Unscoped
    @interface UnscopedThroughAnother {}

    static class CreationHandlers {

        @RequireWorkspaceCreation
        void asksForThePasskey(NewWorkspaces workspaces) {
            workspaces.requireCreationPasskey();
        }

        @RequireWorkspaceCreation
        void asksForNoPasskey() {}
    }

    /** Only a stop that an admin must be able to use at once accepts an earlier check in place of a recent one. */
    @Test
    void shouldAcceptAnEarlierPasskeyCheckOnlyForAStop() {
        assertThat(classes.stream()
                        .map(JavaClass::reflect)
                        .flatMap(type -> Arrays.stream(type.getDeclaredMethods()))
                        .filter(method ->
                                AnnotatedElementUtils.hasAnnotation(method, EarlierPasskeyCheckSuffices.class))
                        .map(method -> method.getDeclaringClass().getSimpleName() + "." + method.getName()))
                .containsExactlyInAnyOrder(
                        "SilentModeAdminController.updateSilentMode",
                        "EmergencyStopAdminController.turnOn",
                        "MentoringOrganizationController.update",
                        "ReviewsOrganizationController.update");
    }

    private static AdminAccess.Scope scope(Class<?> annotation) {
        AdminAccess access = AnnotatedElementUtils.findMergedAnnotation(annotation, AdminAccess.class);
        assertThat(access).as("%s must declare its assurance scope", annotation).isNotNull();
        return Objects.requireNonNull(access).value();
    }
}
