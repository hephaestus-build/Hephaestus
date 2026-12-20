package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMember;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.library.freeze.FreezingArchRule;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreviewcomment.PullRequestReviewComment;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.NamedInterface;

/** The shared mirror is a folder of Work, so Modulith permits its adapters every member type. */
class ScmMemberBoundaryArchTest extends HephaestusArchitectureTest {
    private static final String MIRROR = BASE_PACKAGE + ".work.scm";
    private static final String DOMAIN = MIRROR + ".domain.";

    /** The two provider adapters of Work are folders below the mirror, but they use it from outside. */
    private static final List<String> ADAPTERS = List.of(MIRROR + ".github", MIRROR + ".gitlab");

    // The fixtures in ADR 0188 show why we accept three bytecode limits instead of parsing source:
    // SOURCE annotation arguments, inlined constants and class literals in CLASS-retained type-use annotations.
    @Test
    void shouldUseOnlyPublishedScmMembersOutsideTheMirror() {
        FreezingArchRule.freeze(memberRule())
                .persistIn(LegacyBoundaryBaseline.frozen("private-scm-review-members", "legacy-scm-members"))
                .associateViolationLinesVia(String::equals)
                .check(classes);
    }

    private static ArchRule memberRule() {
        return classes().should(new ArchCondition<JavaClass>("use only published SCM members outside the mirror") {
            private final Set<String> seen = new HashSet<>();

            @Override
            public void check(JavaClass caller, ConditionEvents events) {
                if (inMirror(caller.getPackageName())) return;
                for (String link : links(caller)) {
                    if (seen.add(link)) events.add(SimpleConditionEvent.violated(caller, link));
                }
            }
        });
    }

    private static boolean inMirror(String name) {
        return within(name, MIRROR) && ADAPTERS.stream().noneMatch(adapter -> within(name, adapter));
    }

    private static boolean within(String name, String root) {
        return name.equals(root) || name.startsWith(root + ".");
    }

    static Set<String> links(JavaClass caller) {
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
                .filter(type -> type.isNestedClass() && type.getPackageName().startsWith(DOMAIN))
                .filter(type -> !type.isAnnotatedWith(NamedInterface.class))
                .map(type -> owner + " -> " + type.getName().substring(BASE_PACKAGE.length() + 1))
                .collect(Collectors.toSet());
    }

    @Test
    void shouldRejectAPrivateReviewSidePassedBetweenAdapterCalls() {
        assertThat(new Transfer().threadData().side()).isEqualTo(PullRequestReviewComment.Side.LEFT);
        var transfer = classesWithTests.that(JavaClass.Predicates.equivalentTo(Transfer.class));
        assertThat(memberRule().evaluate(transfer).getFailureReport().getDetails())
                .containsExactly("architecture.ScmMemberBoundaryArchTest ->"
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

    @Test
    void shouldDistinguishPrivateSiblingsEvenWithATypeAnnotation() {
        var before = links(classesWithTests.get(Before.class));
        var after = links(classesWithTests.get(After.class));
        assertThat(before).singleElement().asString().endsWith("Issue$UnstoredNotes");
        assertThat(after).singleElement().asString().endsWith("Issue$StateReason");
        assertThat(links(classesWithTests.get(Annotated.class))).isEqualTo(after);
    }

    private record Before(Issue.UnstoredNotes notes) {}

    private record After(Issue.StateReason reason) {}

    private record Annotated(Issue.@Nullable StateReason reason) {}
}
