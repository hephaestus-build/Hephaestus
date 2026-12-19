package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;

import com.tngtech.archunit.core.domain.JavaMethodCall;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.TeamGuidanceWrites;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Only the mentor runtime calls the team guidance writer, including its read of the prior entry. The seal of a team
 * review is the writer's one caller (TEAM-GUIDANCE § 3.2), and the seal path lives there.
 */
class TeamGuidanceWritesCallerArchTest extends HephaestusArchitectureTest {

    private static final Set<String> WRITER_CALLS = Set.of("priorForTeam", "revise", "retire");

    @Test
    void shouldCallTheTeamGuidanceWriterOnlyFromTheMentorRuntime() {
        noClasses()
                .that()
                .resideOutsideOfPackage(BASE_PACKAGE + ".mentor.runtime..")
                .should()
                .callMethodWhere(describe(
                        "a call of the team guidance writer",
                        (JavaMethodCall call) -> call.getTargetOwner().isAssignableTo(TeamGuidanceWrites.class)
                                && WRITER_CALLS.contains(call.getName())))
                .because("guidance that the seal path did not write could rest on rows that a team member may not read")
                .check(classes);
    }
}
