package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreScopeRule;
import de.tum.cit.aet.hephaestus.delivery.action.RestoreTreatment;
import java.util.List;
import org.junit.jupiter.api.Test;

class RestoreCheckCoverageArchTest extends HephaestusArchitectureTest {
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

    /**
     * The default check proves nothing, so one live action of a checked kind would hold the restore barrier for ever. An
     * adapter that does not declare {@code check} itself, also one that inherits it, must name its kinds as constants in
     * {@code kind()}, and none of them may be checked.
     */
    @Test
    void shouldGiveEveryCheckedActionKindACheckOfItsOwn() {
        var adapters = classes.stream()
                .filter(type -> !type.isInterface() && type.isAssignableTo(ActionAdapter.class))
                .toList();
        assertThat(adapters).isNotEmpty().allSatisfy(adapter -> {
            if (adapter.tryGetMethod("check", ActionCheck.class).isPresent()) return;
            assertThat(kinds(adapter))
                    .as("%s has no check of its own, so its kind() must name only unchecked kinds", adapter.getName())
                    .isNotEmpty()
                    .allSatisfy(kind -> assertThat(kind.restoreTreatment())
                            .as("%s check for %s", adapter.getSimpleName(), kind)
                            .isNotEqualTo(RestoreTreatment.CHECK));
        });
    }

    private static List<ActionKind> kinds(JavaClass adapter) {
        return adapter.tryGetMethod("kind").stream()
                .flatMap(kind -> kind.getFieldAccesses().stream())
                .filter(access -> access.getTargetOwner().isEquivalentTo(ActionKind.class))
                .map(access -> ActionKind.valueOf(access.getTarget().getName()))
                .toList();
    }
}
