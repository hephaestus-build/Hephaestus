package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionCheck;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionEnded;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreScopeRule;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreTreatment;
import java.lang.reflect.Method;
import org.junit.jupiter.api.Test;

class RestoreCheckCoverageArchTest extends HephaestusArchitectureTest {
    @Test
    void shouldDeclareARestoreScopeRuleForEveryActionKind() {
        assertThat(ActionTestSupport.KINDS).allSatisfy(kind -> {
            assertThat(kind.restoreScopeRule())
                    .as("%s restore scope rule", kind)
                    .isNotNull();
            if (kind.restoreTreatment() != RestoreTreatment.CHECK) {
                assertThat(kind.restoreScopeRule()).isEqualTo(RestoreScopeRule.NOT_NEEDED);
            }
        });
    }

    @Test
    void shouldRequireEveryAdapterToDeclareItsRestoreCheckAndEnd() {
        assertThat(ActionAdapter.class.getDeclaredMethods()).noneMatch(Method::isDefault);
        var adapters = classes.stream()
                .filter(type -> !type.isInterface() && type.isAssignableTo(ActionAdapter.class))
                .toList();
        assertThat(adapters).isNotEmpty().allSatisfy(adapter -> {
            assertThat(adapter.tryGetMethod("check", ActionCheck.class))
                    .as(adapter.getName())
                    .isPresent();
            assertThat(adapter.tryGetMethod("ended", ActionEnded.class))
                    .as(adapter.getName())
                    .isPresent();
        });
    }
}
