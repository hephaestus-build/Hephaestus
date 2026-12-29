package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.accounts.auth.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.accounts.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExternalRemovals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.HoldsWorkspaceRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

class DataOwnerArchitectureTest extends HephaestusArchitectureTest {
    @Test
    void shouldGiveEachCatalogToExactlyOneOwner() {
        var owners = classes.stream()
                .filter(type -> type.isAssignableTo(DataOwner.class) && !type.isInterface())
                .toList();
        assertThat(owners)
                .extracting(
                        type -> type.getSimpleName().replace("DataOwner", "").toUpperCase(Locale.ROOT))
                .containsExactlyInAnyOrderElementsOf(List.of(DataOwner.Owner.values()).stream()
                        .map(Enum::name)
                        .toList());
        var catalogs = classes.stream()
                .filter(type -> type.isAnnotatedWith(PersonDataStores.class))
                .toList();
        assertThat(owners.stream()
                        .flatMap(type -> type.getConstructors().stream())
                        .flatMap(constructor -> constructor.getRawParameterTypes().stream())
                        .map(type -> type.isArray() ? type.getComponentType() : type)
                        .filter(type -> type.isAssignableTo(PersonDataCatalog.class))
                        .flatMap(type -> catalogs.stream().filter(catalog -> catalog.isAssignableTo(type.getName()))))
                .containsExactlyInAnyOrderElementsOf(catalogs);
    }

    @Test
    void shouldLetOnlyTheRunnerAskForSectionsAndOnlyTheTwoDownloadsUseIt() {
        var calls = classes.stream()
                .flatMap(type -> type.getAccessesFromSelf().stream())
                .toList();
        assertThat(calls.stream()
                        .filter(call -> call.getName().equals("export")
                                && call.getTargetOwner().isAssignableTo(DataOwner.class))
                        .map(call -> call.getOriginOwner().getName())
                        .distinct())
                .containsExactly(ExportRunner.class.getName());
        assertThat(calls.stream()
                        .filter(call -> call.getName().equals("render")
                                && call.getTargetOwner().isEquivalentTo(ExportRunner.class))
                        .map(call -> call.getOriginOwner().getName())
                        .distinct())
                .containsExactlyInAnyOrder(
                        ExportGenerationWorker.class.getName(),
                        ExportRunner.class.getPackageName() + ".PersonDataDelivery");
        assertThat(calls.stream()
                        .filter(call -> call.getName().equals("export")
                                && call.getTargetOwner().isAssignableTo(PersonDataCatalog.Store.class))
                        .map(call -> call.getOriginOwner())
                        .filter(type -> !type.isAssignableTo(PersonDataCatalog.Store.class))
                        .map(JavaClass::getName)
                        .distinct())
                // Restricted identity repair re-reads actors by the keys of its own Work store.
                .containsExactlyInAnyOrder(
                        OwnedStores.class.getName(),
                        ArchitectureTestConstants.BASE_PACKAGE + ".work.scm.privacy.ScmRestrictedIdentitySweep");
    }

    /** Accounts runs an erasure through each module's one class, so only a store or its owner may name the stores' types. */
    @Test
    void shouldLetTheRunnerOfAnErasureNameOnlyTheOwners() {
        assertThat(classes.stream()
                        .filter(type -> type.getPackageName().equals(ExportRunner.class.getPackageName())
                                && !type.isAssignableTo(PersonDataCatalog.class)
                                && !type.isAssignableTo(PersonDataContributor.class)
                                && !type.isAssignableTo(DataOwner.class))
                        .flatMap(type -> type.getDirectDependenciesFromSelf().stream())
                        .filter(dependency -> List.of(
                                        PersonDataCatalog.class,
                                        PersonDataContributor.class,
                                        HoldsWorkspaceRows.class,
                                        ExternalRemovals.class)
                                .stream()
                                .anyMatch(dependency.getTargetClass()::isAssignableTo))
                        .map(Dependency::getDescription))
                .isEmpty();
    }
}
