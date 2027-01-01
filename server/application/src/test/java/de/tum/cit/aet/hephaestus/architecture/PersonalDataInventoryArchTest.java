package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.IntegrationTables;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.util.ClassUtils;

/** Checks the map against the production declarations without starting Spring or a database. */
@Tag("architecture")
class PersonalDataInventoryArchTest {
    static final Path REPOSITORY_ROOT = Path.of("../..");
    private static final Path PRODUCTION_SOURCES = Path.of("src/main/java/de/tum/cit/aet/hephaestus");
    static final Path MAP = REPOSITORY_ROOT.resolve("docs/admin/dsms/personal-data-map.mdx");

    private static final Pattern CODE_SPAN = Pattern.compile("`([^`]+)`");

    private static final String GUIDE = "See docs/contributor/database-migration.mdx and " + MAP;

    @Test
    void shouldRejectAnExportCitationWithoutTheErasureOwner() {
        String map = "| Store | Person export implementation | Person erasure implementation |\n"
                + "|---|---|---|\n"
                + "| `sample` | `Owner.java` | `Other.java` |\n";
        assertThatThrownBy(() -> verifyCitations(map, new Inventory(Map.of("sample", "`Owner.java`"), Map.of())))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("sample")
                .hasMessageContaining(GUIDE);
    }

    @Test
    void shouldRequireTheDependentTableInItsOwnersErasureColumn() {
        String map = "| Store | Person export implementation | Person erasure implementation |\n"
                + "|---|---|---|\n"
                + "| `sample` | `Owner.java` mentions `copies` | `Owner.java` |\n";
        var declarations = new Inventory(Map.of("sample", "`Owner.java`"), Map.of("copies", "sample"));
        assertThatThrownBy(() -> verifyCitations(map, declarations))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("copies")
                .hasMessageContaining("sample");
    }

    @Test
    void everyCitedEvidenceFileExists() throws IOException {
        List<String> missing = codeSpans().stream()
                .filter(span -> span.endsWith(".java"))
                .filter(span -> !Files.exists(REPOSITORY_ROOT.resolve(span)))
                .toList();

        assertThat(missing).as("Update the missing evidence paths. %s", GUIDE).isEmpty();
    }

    static void verifyCitations(String map, Inventory declarations) {
        List<String> inventory = implementationRows(map);
        Set<String> documented = new TreeSet<>();
        for (String row : inventory) {
            String[] cells = row.split("\\|", -1);
            assertThat(cells.length)
                    .as("Supply the store, export and erasure columns for %s. %s", row, GUIDE)
                    .isGreaterThanOrEqualTo(4);
            for (String store : inventoryStores(row)) {
                assertThat(documented.add(store))
                        .as("Keep one inventory row per store for %s. %s", store, GUIDE)
                        .isTrue();
                String citation = declarations.owners().get(store);
                assertThat(citation)
                        .as("Declare the owner of %s with IntegrationTables or @PersonDataStores. %s", store, GUIDE)
                        .isNotNull();
                assertThat(cells[2])
                        .as("Cite the export owner of %s. %s", store, GUIDE)
                        .contains(citation);
                assertThat(cells[3])
                        .as("Cite the erasure owner of %s. %s", store, GUIDE)
                        .contains(citation);
                declarations.dependents().forEach((table, parent) -> {
                    if (parent.equals(store))
                        assertThat(cells[3])
                                .as("Name %s in the erasure of %s. %s", table, store, GUIDE)
                                .contains("`" + table + "`");
                });
            }
        }
        assertThat(documented)
                .as("List every declared store in the implementation inventory. %s", GUIDE)
                .containsExactlyInAnyOrderElementsOf(declarations.owners().keySet());
    }

    record Inventory(Map<String, String> owners, Map<String, String> dependents) {}

    static Inventory inventory(List<PersonDataCatalog> catalogs) throws IOException {
        Map<String, String> dependents = new TreeMap<>();
        Map<String, String> owners = new TreeMap<>();
        for (Path source : productionSources()) {
            if (!Files.readString(source).contains("@PersonDataStores")) continue;
            Class<?> owner = sourceClass(source);
            PersonDataStores declaration = owner.getDeclaredAnnotation(PersonDataStores.class);
            assertThat(declaration)
                    .as("Declare the stores on %s. %s", source, GUIDE)
                    .isNotNull();
            assertThat(PersonDataCatalog.class.isAssignableFrom(owner))
                    .as("Implement PersonDataCatalog in %s. %s", source, GUIDE)
                    .isTrue();
            String citation = "`server/application/" + source.toString().replace('\\', '/') + "`";
            for (String store : declaration.value()) {
                assertThat(owners.putIfAbsent(store, citation))
                        .as("Keep one contributor owner for %s. %s", store, GUIDE)
                        .isNull();
            }
            for (var dependent : declaration.dependents()) {
                assertThat(declaration.value()).contains(dependent.store());
                assertThat(dependents.putIfAbsent(dependent.table(), dependent.store()))
                        .as("Keep one erasure owner for %s. %s", dependent.table(), GUIDE)
                        .isNull();
            }
        }
        for (var catalog : catalogs) {
            if (!(catalog instanceof IntegrationTables tool)) continue;
            var type = ClassUtils.getUserClass(catalog);
            String citation =
                    "`server/application/src/main/java/" + type.getName().replace('.', '/') + ".java`";
            for (var store : tool.contributors()) {
                assertThat(owners.putIfAbsent(store.store(), citation))
                        .as("Keep one contributor owner for %s. %s", store.store(), GUIDE)
                        .isNull();
            }
        }
        assertThat(dependents.keySet()).doesNotContainAnyElementsOf(owners.keySet());
        return new Inventory(owners, dependents);
    }

    @Test
    void proseAndImplementationCitationsDoNotDeclareStoreOwnership() {
        String map = "| Store | Person export implementation | Person erasure implementation |\n"
                + "|---|---|---|\n"
                + "| `owned_store` | `Owner.java` mentions `unowned_store` | `Owner.java` |\n"
                + "\n### Notes\n"
                + "| `unowned_store` | `Owner.java` | `Owner.java` |\n";
        assertThat(implementationRows(map)).hasSize(1);
        assertThat(inventoryStores(implementationRows(map).getFirst())).containsExactly("owned_store");
    }

    private static List<String> implementationRows(String map) {
        String header = "| Store | Person export implementation | Person erasure implementation |";
        int start = map.indexOf(header);
        assertThat(start)
                .as("Restore the person-store implementation inventory. %s", GUIDE)
                .isNotNegative();
        return map.substring(start + header.length())
                .stripLeading()
                .lines()
                .takeWhile(line -> line.startsWith("|"))
                .filter(line -> line.startsWith("| `"))
                .toList();
    }

    private static List<String> inventoryStores(String row) {
        Matcher spans = CODE_SPAN.matcher(row.split("\\|", -1)[1]);
        return spans.results().map(match -> match.group(1)).toList();
    }

    private static Class<?> sourceClass(Path source) {
        String className = "de.tum.cit.aet.hephaestus."
                + PRODUCTION_SOURCES
                        .relativize(source)
                        .toString()
                        .replace('/', '.')
                        .replace('\\', '.')
                        .replace(".java", "");
        try {
            return Class.forName(className, false, PersonalDataInventoryArchTest.class.getClassLoader());
        } catch (ClassNotFoundException exception) {
            throw new IllegalStateException("Cannot inspect a production class", exception);
        }
    }

    static Set<String> codeSpans() throws IOException {
        Set<String> spans = new TreeSet<>();
        Matcher matcher = CODE_SPAN.matcher(Files.readString(MAP));
        while (matcher.find()) {
            spans.add(matcher.group(1));
        }
        return spans;
    }

    private static List<Path> productionSources() throws IOException {
        try (var paths = Files.walk(PRODUCTION_SOURCES)) {
            return paths.filter(candidate -> candidate.toString().endsWith(".java"))
                    .toList();
        }
    }
}
