package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Organization for native database tests that open their own connections outside Spring. */
public final class NativeOrganization {
    private NativeOrganization() {}

    public static void seed(TestDatabase database) {
        jdbc(database)
                .update("INSERT INTO organization(id, name, host) VALUES (978000, 'Native', 'native.example.test')");
    }

    /** The two workspaces and the connected pull request used by the native review tests. */
    public static void seedWork(TestDatabase database) {
        seed(database);
        jdbc(bind(database)).execute("""
                INSERT INTO workspace(id,slug,display_name,account_login,account_type,status)
                VALUES (978001,'native-results','Native results','native-results','ORG','ACTIVE'),
                       (978002,'foreign-results','Foreign results','foreign-results','ORG','ACTIVE');
                INSERT INTO integration_server(id,type,server_url)
                VALUES (978007,'GITHUB','https://github.com');
                INSERT INTO connection(id,workspace_id,kind,server_id,credentials_associated_data,state,config,server_url,origin)
                VALUES (978008,978001,'GITHUB',978007,'native-results','ACTIVE','{"mode":"GITHUB_PAT"}',
                        'https://github.com','https://github.com');
                INSERT INTO item(id,workspace_id,kind,server_id,source_tool,native_id,acting_connection_id)
                VALUES (978006,978001,'github.pull_request',978007,'GITHUB','42',978008);
                INSERT INTO item_connection(workspace_id,connection_id,item_id,source_tool,server_id)
                VALUES (978001,978008,978006,'GITHUB',978007)
                """);
    }

    private static JdbcTemplate jdbc(TestDatabase database) {
        return new JdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
    }

    public static String jdbcUrl(TestDatabase database) {
        return database.jdbcUrl() + "?options=-c%20hephaestus.organization_id=978000";
    }

    /** Bind only connections to the finished copy. Template names come from the unmodified URL. */
    public static TestDatabase bind(TestDatabase database) {
        return new TestDatabase(jdbcUrl(database), database.username(), database.password());
    }
}
