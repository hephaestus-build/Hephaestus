import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import liquibase.database.jvm.JdbcConnection;
import liquibase.ext.hibernate.customfactory.CustomMetadataFactory;
import liquibase.ext.hibernate.database.HibernateDatabase;
import liquibase.ext.hibernate.database.HibernateSpringPackageDatabase;
import liquibase.ext.hibernate.database.connection.HibernateConnection;
import liquibase.integration.commandline.LiquibaseCommandLine;
import org.hibernate.boot.Metadata;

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
