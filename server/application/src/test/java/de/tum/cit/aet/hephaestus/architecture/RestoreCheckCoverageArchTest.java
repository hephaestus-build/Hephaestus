package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScopeRule;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreTreatment;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("architecture")
class RestoreCheckCoverageArchTest {
    @Test
    void shouldDeclareARestoreScopeRuleForEveryActionKind() {
        assertThat(ActionKind.values()).allSatisfy(kind -> {
            assertThat(kind.restoreScopeRule())
                    .as("%s restore scope rule", kind)
                    .isNotNull();
            if (kind.restoreTreatment() != RestoreTreatment.CHECK) {
                assertThat(kind.restoreScopeRule()).isEqualTo(RestoreScopeRule.NOT_NEEDED);
            }
        });
    }
}
