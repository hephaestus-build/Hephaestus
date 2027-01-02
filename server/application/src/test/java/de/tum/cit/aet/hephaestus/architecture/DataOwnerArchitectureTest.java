package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.Dependency;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataDeliveryController;
import de.tum.cit.aet.hephaestus.accounts.privacy.export.ExportGenerationWorker;
import de.tum.cit.aet.hephaestus.platform.privacy.ExportRunner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.HoldsWorkspaceRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnedStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataRows;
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
                .filter(type -> type.isAssignableTo(PersonDataCatalog.class)
                        && !type.isInterface()
                        && !type.getModifiers().contains(JavaModifier.ABSTRACT))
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
                        PersonDataDeliveryController.class.getPackageName() + ".PersonDataDelivery");
        assertThat(calls.stream()
                        .filter(call -> call.getName().equals("export")
                                && call.getTargetOwner().isAssignableTo(PersonDataCatalog.Store.class))
                        .map(call -> call.getOriginOwner())
                        .filter(type -> !type.isAssignableTo(PersonDataCatalog.Store.class))
                        .map(JavaClass::getName)
                        .distinct())
                .containsExactly(PersonDataRows.class.getName());
    }

    @Test
    void shouldRunEveryErasureStepThroughTheRunner() {
        var calls = classes.stream()
                .flatMap(type -> type.getAccessesFromSelf().stream())
                .filter(call -> call.getTargetOwner().isEquivalentTo(DataOwner.Step.class))
                .filter(call -> List.of("prepare", "lockWorkspaces", "erase").contains(call.getName()))
                .toList();
        assertThat(calls).extracting(call -> call.getName()).contains("prepare", "lockWorkspaces", "erase");
        assertThat(calls)
                .extracting(call -> call.getOriginOwner().getName())
                .containsOnly(ExportRunner.class.getPackageName() + ".PersonDataRunner");
    }

    /** Platform runs erasure through each data owner. Only a store or its owner may name the stores' types. */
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
                                        OwnedStores.class)
                                .stream()
                                .anyMatch(dependency.getTargetClass()::isAssignableTo))
                        .map(Dependency::getDescription))
                .isEmpty();
    }
}
