package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaMethod;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireAtLeastWorkspaceAdmin;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.RequireWorkspaceAdminMembership;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.ReviewAnswersController;
import io.swagger.v3.oas.annotations.Operation;
import java.util.Arrays;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;

class PracticeReviewHttpSurfaceTest extends HephaestusArchitectureTest {
    @Test
    void shouldExposeOnlyFrozenReviewMutationsToAdmins() {
        var controllers = classes.stream()
                .filter(type -> type.isAnnotatedWith(RequestMapping.class))
                .filter(type -> Arrays.stream(
                                type.getAnnotationOfType(RequestMapping.class).value())
                        .anyMatch(path -> path.startsWith("/practices/reviews")))
                .filter(type -> !type.isEquivalentTo(ReviewAnswersController.class))
                .toList();
        assertThat(controllers).isNotEmpty();
        assertThat(controllers)
                .allMatch(type -> type.isAnnotatedWith(RequireAtLeastWorkspaceAdmin.class)
                        || type.isAnnotatedWith(RequireWorkspaceAdminMembership.class));
        Set<String> creates = Set.of("createCheckMark", "cancelReview");
        var unsupported = controllers.stream()
                .flatMap(type -> type.getMethods().stream())
                .filter(method -> method.isAnnotatedWith(RequestMapping.class)
                        || method.isMetaAnnotatedWith(RequestMapping.class))
                .filter(method -> {
                    if (method.isAnnotatedWith(GetMapping.class)) return false;
                    if (!method.isAnnotatedWith(Operation.class)) return true;
                    String operation =
                            method.getAnnotationOfType(Operation.class).operationId();
                    return !(method.isAnnotatedWith(PostMapping.class) && creates.contains(operation))
                            && !(method.isAnnotatedWith(DeleteMapping.class) && operation.equals("removeCheckMark"));
                })
                .map(method -> method.getFullName())
                .sorted()
                .toList();
        assertThat(unsupported).isEmpty();
    }

    /** Who can open the work reads the answers about it and can disagree. Only an admin decides who is right. */
    @Test
    void shouldLetOnlyAdminsDecideADisagreement() {
        var decide = classes.get(ReviewAnswersController.class).getMethods().stream()
                .filter(method -> method.isAnnotatedWith(PatchMapping.class))
                .toList();
        assertThat(decide).hasSize(1).allMatch(method -> method.isAnnotatedWith(RequireAtLeastWorkspaceAdmin.class));
    }

    /** A person changes feedback only through its answer: the card and the decisions are read, never written. */
    @Test
    void shouldGiveNobodyARouteThatWithdrawsOrRestoresFeedback() {
        var writes = classes.stream()
                .filter(type -> type.isAnnotatedWith(RequestMapping.class))
                .flatMap(type -> type.getMethods().stream())
                .filter(method -> method.isMetaAnnotatedWith(RequestMapping.class))
                .filter(method -> !method.isAnnotatedWith(GetMapping.class))
                .filter(method -> route(method).matches(".*/feedback/.*/(card|decisions)(/.*)?"))
                .map(JavaMethod::getFullName)
                .toList();
        assertThat(writes).isEmpty();
    }

    private static String route(JavaMethod method) {
        var type = AnnotatedElementUtils.findMergedAnnotation(method.getOwner().reflect(), RequestMapping.class);
        var own = AnnotatedElementUtils.findMergedAnnotation(method.reflect(), RequestMapping.class);
        return String.join("", Objects.requireNonNull(type).path())
                + String.join("", Objects.requireNonNull(own).path());
    }
}
