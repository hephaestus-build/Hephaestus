package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import de.tum.cit.aet.hephaestus.architecture.verticalfixture.accounts.Replacement;
import de.tum.cit.aet.hephaestus.architecture.verticalfixture.accounts.ReverseLookup;
import de.tum.cit.aet.hephaestus.architecture.verticalfixture.accounts.Transfer;
import de.tum.cit.aet.hephaestus.architecture.verticalfixture.accounts.spi.AccountContract;
import de.tum.cit.aet.hephaestus.architecture.verticalfixture.workspaces.Workspace;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

class VerticalBoundaryArchTest extends HephaestusArchitectureTest {
    private static final String FIXTURE = BASE_PACKAGE + ".architecture.verticalfixture";
    private static final String REVERSE = "accounts.ReverseLookup -> workspaces.Workspace";
    private static final Map<JavaClass, String> NAMES =
            fixture(Workspace.class, AccountContract.class, ReverseLookup.class, Replacement.class, Transfer.class)
                    .stream()
                    .collect(Collectors.toMap(
                            type -> type, type -> type.getName().substring(FIXTURE.length() + 1)));

    @Test
    void shouldKeepOnlyTheRemainingCrossVerticalDependencies() throws IOException {
        VerticalBoundaries.check(ModulithVerificationTest.applicationModules(), classes);
    }

    @Test
    void shouldEnforceNamedInterfacesAndCyclesInDeclaredModules() {
        var clean = ApplicationModules.of(
                FIXTURE,
                location -> !location.contains("ReverseLookup.class")
                        && !location.contains("Replacement.class")
                        && !location.contains("Transfer.class")
                        && !location.contains("PrivateReader.class"));
        assertThat(clean.getModuleByName("workspaces").orElseThrow().contains(Workspace.class))
                .isTrue();
        clean.verify();
        var broken = ApplicationModules.of(FIXTURE, location -> true);
        var violations = broken.detectViolations().getMessages();
        assertThat(violations).anyMatch(message -> message.contains("Cycle detected"));
        assertThat(violations)
                .anyMatch(message -> message.contains("non-exposed type") && message.contains("AccountDetails"));
        assertThat(violations)
                .noneMatch(message -> message.contains("non-exposed type") && message.contains("AccountContract"));
    }

    @Test
    void shouldRejectTheReverseEdgeEvenWhenModulithAllowsItsTarget() {
        VerticalBoundaries.frozen(NAMES, "workspaces", List.of()).check(fixture(Workspace.class));
        var reverse = fixture(ReverseLookup.class);
        assertThatThrownBy(() ->
                        VerticalBoundaries.frozen(NAMES, "accounts", List.of()).check(reverse))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(REVERSE);
        VerticalBoundaries.frozen(NAMES, "accounts", List.of(REVERSE)).check(reverse);
    }

    @Test
    void shouldCountATypePassedBetweenCallsWithoutAnExplicitReference() {
        assertThat(classesWithTests.get(Transfer.class).getDirectDependenciesFromSelf())
                .noneMatch(dependency -> dependency.getTargetClass().isEquivalentTo(Workspace.class));
        assertThatThrownBy(() ->
                        VerticalBoundaries.frozen(NAMES, "accounts", List.of()).check(fixture(Transfer.class)))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("accounts.Transfer -> workspaces.Workspace");
    }

    @Test
    void shouldRequireRemovingAFixedEdgeAndRejectItsReplacement() {
        var frozen = VerticalBoundaries.frozen(NAMES, "accounts", List.of(REVERSE));
        assertThatThrownBy(() -> frozen.check(fixture(AccountContract.class)))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(REVERSE);
        assertThatThrownBy(() -> frozen.check(fixture(Replacement.class)))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(REVERSE);
        assertThatThrownBy(() -> frozen.check(fixture(ReverseLookup.class, Replacement.class)))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("accounts.Replacement -> workspaces.Workspace");
    }

    @Test
    void shouldRejectEvenFrozenEdgesInBothDirectionsForMovedPilotOwners() {
        Map<String, List<String>> edges =
                Map.of("accounts", List.of("accounts.Lookup -> operations.Flag"), "operations", List.of());
        assertThatThrownBy(() -> VerticalBoundaries.requireClean("accounts", edges))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("accounts outgoing");
        assertThatThrownBy(() -> VerticalBoundaries.requireClean("operations", edges))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("operations incoming");
        VerticalBoundaries.requireClean("operations", Map.of("operations", List.of()));
    }

    private static JavaClasses fixture(Class<?>... sources) {
        return classesWithTests.that(
                describe("selected sources", type -> Arrays.stream(sources).anyMatch(type::isEquivalentTo)));
    }
}
