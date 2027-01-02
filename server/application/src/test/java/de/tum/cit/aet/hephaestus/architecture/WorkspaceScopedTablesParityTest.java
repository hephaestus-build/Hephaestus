package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceScopedTables;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Asserts parity between the two tenancy allowlists:
 * <ul>
 *   <li>Production SSOT: {@link WorkspaceScopedTables#GLOBAL_TABLES} (snake_case table
 *       names; consumed by the runtime SQL inspector)</li>
 *   <li>Architecture allowlist: {@code DataIsolationArchitectureTest.GLOBAL_ENTITIES}
 *       (CamelCase entity class names; consumed by the arch tests)</li>
 * </ul>
 *
 * <p>Adding a global entity to one list but not the other causes silent drift: either the
 * runtime inspector flags a legitimately global query (false positive under THROW), or
 * the arch tests miss a workspace-scoped entity that ought to be checked. This test
 * fails fast when the two lists diverge.
 *
 * <p>The arch-test allowlist intentionally excludes Liquibase machinery
 * (databasechangelog, databasechangeloglock) — those aren't @Entity classes. We
 * subtract them when comparing.
 */
@Tag("architecture")
@DisplayName("Tenancy SSOT Parity")
class WorkspaceScopedTablesParityTest extends HephaestusArchitectureTest {

    /** A JDBC repository maps these tables, so no entity has them. */
    private static final Set<String> WITHOUT_ENTITY = Set.of("learning_catalog_entry");

    @Test
    @DisplayName("GLOBAL_TABLES (prod) and GLOBAL_ENTITIES (arch) describe the same set")
    void productionAndArchAllowlistsMatch() {
        Set<String> archEntitiesSnakeCase = DataIsolationArchitectureTest.GLOBAL_ENTITIES.stream()
                .flatMap(WorkspaceScopedTablesParityTest::tablesOf)
                .collect(Collectors.toUnmodifiableSet());

        Set<String> productionTablesExcludingLiquibase = WorkspaceScopedTables.GLOBAL_TABLES.stream()
                .filter(t -> !t.equals("databasechangelog"))
                .filter(t -> !t.equals("databasechangeloglock"))
                .filter(t -> !WITHOUT_ENTITY.contains(t))
                .collect(Collectors.toUnmodifiableSet());

        assertThat(productionTablesExcludingLiquibase)
                .as("Production allowlist must match arch-test allowlist (Liquibase tables "
                        + "excluded — those are not @Entity classes). When this fails, update "
                        + "BOTH lists with the same entity in the same commit.")
                .containsExactlyInAnyOrderElementsOf(archEntitiesSnakeCase);
    }

    /** The table of each entity of this name, with its schema if it has one: two tools can use the same class name. */
    private static Stream<String> tablesOf(String entityName) {
        return classes.stream()
                .filter(javaClass -> javaClass.getSimpleName().equals(entityName))
                .filter(javaClass -> javaClass.isAnnotatedWith(Entity.class))
                .map(javaClass -> javaClass
                        .tryGetAnnotationOfType(Table.class)
                        .map(table -> tableOf(table, entityName))
                        .orElseGet(() -> toSnakeCase(entityName)));
    }

    private static String tableOf(Table table, String entityName) {
        // A quoted identifier, such as "user", names the same table.
        String name =
                table.name().isBlank() ? toSnakeCase(entityName) : table.name().replace("\"", "");
        return table.schema().isEmpty() ? name : table.schema() + "." + name;
    }

    /** Converts CamelCase entity name to snake_case table name. Matches Hibernate's
     * {@code SpringPhysicalNamingStrategy} default. */
    private static String toSnakeCase(String camel) {
        return camel.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }
}
