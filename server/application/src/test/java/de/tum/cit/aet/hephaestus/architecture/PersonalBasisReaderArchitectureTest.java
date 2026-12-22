package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaCodeUnitAccess;
import de.tum.cit.aet.hephaestus.mentor.runtime.AttemptLease;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorTeamAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamAttemptLease;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalCommitments;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Only the holder of a personal attempt's lease reaches the reader that records what the attempt read (#6019).
 * {@link AccountOwnedWriteAdmissionArchitectureTest} keeps that reader the one caller of the record.
 */
class PersonalBasisReaderArchitectureTest extends HephaestusArchitectureTest {
    /**
     * Follows the reader back through every caller. Each path must start in a prepare, which locks the attempt and
     * proves the caller's lease first; any other start could record on an attempt that it does not hold.
     */
    @Test
    void shouldReachThePersonalCommitmentsReaderOnlyThroughAPrepare() {
        var personal = classes.get(MentorAttempts.class).getMethod("prepare", AttemptLease.class);
        var team = classes.get(MentorTeamAttempts.class).getMethod("prepare", TeamAttemptLease.class);
        var reached = new HashSet<JavaCodeUnit>();
        var pending = new ArrayDeque<JavaCodeUnit>();
        pending.add(classes.get(PersonalCommitments.class).getMethod("forTurn", long.class, UUID.class));
        while (!pending.isEmpty()) {
            var unit = pending.remove();
            if (!reached.add(unit) || unit.equals(personal) || unit.equals(team)) continue;
            var callers = callersOf(unit);
            assertThat(callers)
                    .as("Read what a personal attempt depends on only inside its prepare, not from "
                            + unit.getFullName())
                    .isNotEmpty();
            pending.addAll(callers);
        }
        assertThat(reached).contains(personal);
    }

    /** Every method, lambda or method reference that names the unit, through its own type, a supertype or a subtype. */
    private static List<JavaCodeUnit> callersOf(JavaCodeUnit unit) {
        return classes.stream()
                .flatMap(type -> type.getCodeUnitAccessesFromSelf().stream())
                .filter(access -> access.getName().equals(unit.getName())
                        && access.getTarget()
                                .getRawParameterTypes()
                                .getNames()
                                .equals(unit.getRawParameterTypes().getNames())
                        && (access.getTargetOwner().isAssignableTo(unit.getOwner().getName())
                                || unit.getOwner().isAssignableTo(access.getTargetOwner().getName())))
                .map(JavaCodeUnitAccess::getOrigin)
                .toList();
    }
}
