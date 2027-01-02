import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import liquibase.change.Change;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.diff.ObjectDifferences;
import liquibase.diff.output.DiffOutputControl;
import liquibase.diff.output.changelog.ChangeGeneratorFactory;
import liquibase.diff.output.changelog.core.ChangedColumnChangeGenerator;
import liquibase.ext.hibernate.customfactory.CustomMetadataFactory;
import liquibase.ext.hibernate.database.HibernateDatabase;
import liquibase.ext.hibernate.database.HibernateSpringPackageDatabase;
import liquibase.ext.hibernate.database.connection.HibernateConnection;
import liquibase.integration.commandline.LiquibaseCommandLine;
import liquibase.structure.DatabaseObject;
import liquibase.structure.core.Column;
import liquibase.structure.core.DataType;
import org.hibernate.boot.Metadata;
import org.postgresql.core.BaseConnection;
import org.postgresql.core.TypeInfo;

/**
 * Compares the entities with the database, one schema after the other, and writes every difference to one changelog.
 *
 * <p>GitLab and GitHub both have a table {@code issue}. liquibase-hibernate finds a table by its name alone and reports
 * all of them in its one schema HIBERNATE. So each comparison sees only the entity tables of its own schema. Gradle
 * starts this file from its source, because the packaged server does not contain it.
 */
public final class SchemaDiff {
    private static final String ENTITIES = "hibernate:spring:de.tum.cit.aet.hephaestus?"
            + "dialect=org.hibernate.dialect.PostgreSQLDialect"
            + "&hibernate.physical_naming_strategy=org.hibernate.boot.model.naming.CamelCaseToUnderscoresNamingStrategy"
            + "&hibernate.implicit_naming_strategy=org.springframework.boot.hibernate.SpringImplicitNamingStrategy";
    private static String compared = "";

    /** The schemas, separated by commas, and then the arguments of Liquibase. */
    public static void main(String[] args) {
        ChangeGeneratorFactory.getInstance().register(new PostgresColumnChanges());
        for (var schema : args[0].split(",")) {
            compared = schema;
            var arguments = new ArrayList<>(List.of(args).subList(1, args.length));
            arguments.add("--schemas=" + schema);
            // Without this, Liquibase reports nothing that only the entities have.
            arguments.add("--default-schema-name=" + schema);
            arguments.add("--reference-schemas=HIBERNATE");
            arguments.add("--reference-url=hibernate:spring:" + EntitiesOfOneSchema.class.getName() + "?"
                    + ENTITIES.substring(ENTITIES.indexOf('?') + 1));
            int exit = new LiquibaseCommandLine().execute(arguments.toArray(String[]::new));
            if (exit != 0) System.exit(exit);
        }
    }

    // liquibase-hibernate discards a change of type if either size is absent or the sizes agree.
    // Use Liquibase core for the change and let the PostgreSQL driver resolve aliases such as bigint and int8.
    private static final class PostgresColumnChanges extends ChangedColumnChangeGenerator {
        @Override
        public int getPriority(Class<? extends DatabaseObject> type, Database database) {
            return type == Column.class ? PRIORITY_ADDITIONAL + 1 : PRIORITY_NONE;
        }

        @Override
        protected void handleTypeDifferences(
                Column column,
                ObjectDifferences differences,
                DiffOutputControl control,
                List<Change> changes,
                Database reference,
                Database actual) {
            var difference = differences.getDifference("type");
            if (difference == null) return;
            var expected = (DataType) difference.getReferenceValue();
            var found = (DataType) difference.getComparedValue();
            var connection = (JdbcConnection) actual.getConnection();
            var types = ((BaseConnection) connection.getUnderlyingConnection()).getTypeInfo();
            // JDBC also reports sizes for fixed types, such as the five digits of a smallint.
            boolean resized = expected.getColumnSize() != null
                    && found.getColumnSize() != null
                    && !expected.getColumnSize().equals(found.getColumnSize());
            if (resized
                    || !Objects.equals(expected.getDecimalDigits(), found.getDecimalDigits())
                    || !nativeType(types, expected).equals(nativeType(types, found))) {
                super.handleTypeDifferences(column, differences, control, changes, reference, actual);
            }
        }

        private static String nativeType(TypeInfo types, DataType type) {
            String name = type.getTypeName().toLowerCase(Locale.ROOT).replace(" array", "[]");
            boolean array = name.endsWith("[]");
            String element = array ? name.substring(0, name.length() - 2) : name;
            String nativeName = switch (element) {
                case "bigserial" -> "int8";
                case "timestamp with timezone" -> "timestamptz";
                default -> types.getTypeForAlias(element);
            };
            return array ? nativeName + "[]" : nativeName;
        }
    }

    /** Liquibase makes it by its name. */
    public static final class EntitiesOfOneSchema implements CustomMetadataFactory {
        @Override
        public Metadata getMetadata(HibernateDatabase database, HibernateConnection connection) {
            try {
                var entities = new HibernateSpringPackageDatabase();
                entities.setConnection(
                        new JdbcConnection(new HibernateConnection(ENTITIES, connection.getResourceAccessor())));
                var metadata = entities.getMetadata();
                for (var namespace : metadata.getDatabase().getNamespaces()) {
                    var name = namespace.getName().schema();
                    var schema = name == null ? "public" : name.getText();
                    // liquibase-hibernate takes a foreign key only from a table that names no schema of its own.
                    namespace.getTables().forEach(table -> table.setSchema(compared.equals(schema) ? null : schema));
                    if (compared.equals(schema)) continue;
                    // liquibase-hibernate also adds the table of each collection.
                    metadata.getCollectionBindings()
                            .removeIf(collection -> namespace.getTables().contains(collection.getCollectionTable()));
                    namespace.getTables().clear();
                    ((Collection<?>) namespace.getSequences()).clear();
                }
                return metadata;
            } catch (Exception failure) {
                throw new IllegalStateException(failure);
            }
        }
    }
}
