package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMember;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.RequestedReviewer;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.NamedInterface;

/** The shared mirror is a folder of Work, so Modulith permits its adapters every member type. */
class PrivateScmReviewMembersArchTest extends HephaestusArchitectureTest {
    private static final String MIRROR = BASE_PACKAGE + ".work.scm";

    /** The two provider adapters of Work are folders below the mirror, but they use it from outside. */
    private static final List<String> ADAPTERS = List.of(MIRROR + ".github", MIRROR + ".gitlab");

    // The fixtures in ADR 0188 show why we accept three bytecode limits instead of parsing source:
    // SOURCE annotation arguments, inlined constants and class literals in CLASS-retained type-use annotations.
    @Test
    void shouldLimitPrivateReviewMembersOutsideTheMirror() {
        var uses = classes.stream()
                .filter(type -> !inMirror(type.getPackageName()))
                .flatMap(type -> links(type).stream())
                .collect(Collectors.toSet());
        LegacyBoundaryBaseline.assertMatches("private-scm-review-members", uses);
    }

    private static boolean inMirror(String name) {
        return within(name, MIRROR) && ADAPTERS.stream().noneMatch(adapter -> within(name, adapter));
    }

    private static boolean within(String name, String root) {
        return name.equals(root) || name.startsWith(root + ".");
    }

    private static Set<String> links(JavaClass caller) {
        var direct = caller.getDirectDependenciesFromSelf().stream().map(Dependency::getTargetClass);
        // A direct access dependency names the owner. Its member signature can carry an SCM type
        // between two adapter calls, including a type argument erased at the call site.
        var signatures = caller.getAccessesFromSelf().stream()
                .flatMap(access -> access.getTarget().resolveMember().stream())
                .map(JavaMember::getAllInvolvedRawTypes)
                .flatMap(Set::stream);
        String owner = caller.getName().split("[$]", 2)[0].substring(BASE_PACKAGE.length() + 1);
        return Stream.concat(direct, signatures)
                .map(JavaClass::getBaseComponentType)
                .filter(type -> type.isEquivalentTo(RequestedReviewer.ReviewState.class)
                        || type.isEquivalentTo(PullRequestReviewComment.Side.class))
                .filter(type -> !type.isAnnotatedWith(NamedInterface.class))
                .map(type -> owner + " -> " + type.getName().substring(BASE_PACKAGE.length() + 1))
                .collect(Collectors.toSet());
    }

    @Test
    void shouldRejectAPrivateReviewSidePassedBetweenAdapterCalls() {
        assertThat(new Transfer().threadData().side()).isEqualTo(PullRequestReviewComment.Side.LEFT);
        assertThat(links(classesWithTests.get(Transfer.class)))
                .containsExactly("architecture.PrivateScmReviewMembersArchTest ->"
                        + " work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment$Side");
    }

    private static final class Transfer {
        ThreadData threadData() {
            return new ThreadData(Comments.deriveSide());
        }
    }

    private static final class Comments {
        static PullRequestReviewComment.Side deriveSide() {
            return PullRequestReviewComment.Side.LEFT;
        }
    }

    private record ThreadData(PullRequestReviewComment.Side side) {}
}
