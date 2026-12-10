package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaModifier;
import de.tum.cit.aet.hephaestus.mentor.runtime.OwnerKind;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * A person's erasure waits only for the retracts of the person's own mentor posts (B40-WAIT row 21): no layer writes a
 * team-owned mentor effect yet, except the erasure's own team retracts. This fails when production code starts to use
 * {@link OwnerKind#TEAM} anywhere else. If that code writes a team-owned effect, extend the erasure's wait
 * ({@code MentorErasureRemovals}) to the team retracts first, then add the method here.
 */
class MentorTeamEffectTripwireTest extends HephaestusArchitectureTest {

    @Test
    void shouldUseTheTeamOwnerOnlyForTheErasuresTeamRetracts() {
        var uses = new TreeSet<String>();
        for (var type : classes) {
            // An enum's own initializer and a compiler-made switch map only read the constant.
            if (type.isEquivalentTo(OwnerKind.class) || type.getModifiers().contains(JavaModifier.SYNTHETIC)) continue;
            type.getFieldAccessesFromSelf().stream()
                    .filter(access -> access.getTarget().getOwner().isEquivalentTo(OwnerKind.class))
                    .filter(access -> access.getTarget().getName().equals(OwnerKind.TEAM.name()))
                    .forEach(access -> uses.add(access.getOrigin().getFullName()));
        }

        assertThat(uses)
                .as("production uses of OwnerKind.TEAM; a team effect writer must extend the erasure's retract wait")
                .containsExactly(
                        "de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffects.retractTeam(long, java.util.UUID, long)");
    }
}
