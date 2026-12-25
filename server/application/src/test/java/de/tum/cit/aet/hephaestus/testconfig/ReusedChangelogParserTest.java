package de.tum.cit.aet.hephaestus.testconfig;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import liquibase.changelog.ChangeLogParameters;
import liquibase.changelog.DatabaseChangeLog;
import liquibase.exception.ChangeLogParseException;
import liquibase.exception.LiquibaseException;
import liquibase.parser.ChangeLogParser;
import liquibase.parser.ChangeLogParserFactory;
import liquibase.parser.core.xml.XMLChangeLogSAXParser;
import liquibase.resource.DirectoryResourceAccessor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReusedChangelogParserTest extends BaseUnitTest {

    private static final String FILE = "changelog.xml";

    @TempDir
    private Path directory;

    private DirectoryResourceAccessor resources;
    private ChangeLogParser registered;

    @BeforeEach
    void open() throws Exception {
        resources = new DirectoryResourceAccessor(directory);
        write("first");
        registered = ChangeLogParserFactory.getInstance().getParser(FILE, resources);
    }

    @Test
    void shouldGiveTheChangeSetsOfLiquibaseWhenAFileIsReadAgain() throws Exception {
        assertThat(registered).isInstanceOf(ReusedChangelogParser.class);
        var expected = sql(new XMLChangeLogSAXParser(), "one");

        assertThat(sql(registered, "one")).isEqualTo(expected).containsExactly("first", "SELECT 'one'");
        assertThat(sql(registered, "one")).isEqualTo(expected);
    }

    @Test
    void shouldExpandTheParametersOfEachReader() throws Exception {
        assertThat(sql(registered, "one")).contains("SELECT 'one'");
        assertThat(sql(registered, "two")).contains("SELECT 'two'");
    }

    @Test
    void shouldReadAFileAgainWhenItsBytesChanged() throws Exception {
        assertThat(sql(registered, "one")).contains("first");
        write("second");
        assertThat(sql(registered, "one")).contains("second").doesNotContain("first");
    }

    @Test
    void shouldRefuseAChangedFileThatBreaksTheSchema() throws Exception {
        assertThat(sql(registered, "one")).contains("first");
        Files.writeString(
                directory.resolve(FILE),
                Files.readString(directory.resolve(FILE)).replace("<sql>", "<unknown/><sql>"));

        assertThatThrownBy(() -> sql(registered, "one")).isInstanceOf(ChangeLogParseException.class);
    }

    @Test
    void shouldRefuseAnUnknownChangeOfAnotherNamespaceEachTime() throws Exception {
        Files.writeString(
                directory.resolve(FILE),
                Files.readString(directory.resolve(FILE))
                        .replace("<sql>", "<x:unknown xmlns:x=\"http://example.org/x\"/><sql>"));

        for (int read = 0; read < 2; read++)
            assertThatThrownBy(() -> sql(registered, "one")).hasMessageContaining("Unknown change type");
    }

    /** The id of the one change set and its statement. */
    private List<String> sql(ChangeLogParser parser, String value) throws LiquibaseException {
        var parameters = new ChangeLogParameters();
        parameters.set("value", value);
        DatabaseChangeLog changelog = parser.parse(FILE, parameters, resources);
        assertThat(changelog.getChangeSets()).hasSize(1);
        var changeSet = changelog.getChangeSets().getFirst();
        assertThat(changeSet.getChanges()).hasSize(1);
        return List.of(
                changeSet.getId(),
                String.valueOf(changeSet.getChanges().getFirst().getSerializableFieldValue("sql")));
    }

    private void write(String id) throws Exception {
        Files.writeString(directory.resolve(FILE), """
                <?xml version="1.0" encoding="UTF-8"?>
                <databaseChangeLog
                    xmlns="http://www.liquibase.org/xml/ns/dbchangelog"
                    xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                    xsi:schemaLocation="http://www.liquibase.org/xml/ns/dbchangelog
                        http://www.liquibase.org/xml/ns/dbchangelog/dbchangelog-latest.xsd">
                    <changeSet id="%s" author="test">
                        <sql>SELECT '${value}'</sql>
                    </changeSet>
                </databaseChangeLog>
                """.formatted(id));
    }
}
