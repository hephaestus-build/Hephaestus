package de.tum.cit.aet.hephaestus.platform.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.architecture.HephaestusArchitectureTest;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonOwned;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceScopedTables;
import jakarta.persistence.Table;
import org.junit.jupiter.api.Test;

class TableScopeArchitectureTest extends HephaestusArchitectureTest {
    @Test
    void shouldKeepSharedMirrorsAndPersonOwnedEntitiesInTheirDeclaredScopes() {
        assertThat(TableScope.INSTANCE.tables()).containsAll(WorkspaceScopedTables.MIRROR_TABLES);
        var marked = classes.stream()
                .filter(type -> type.isAnnotatedWith(PersonOwned.class))
                .map(type -> type.getAnnotationOfType(Table.class).name())
                .toList();
        assertThat(marked)
                .isNotEmpty()
                .allMatch(table -> TableScope.PERSON.tables().contains(table));
    }
}
