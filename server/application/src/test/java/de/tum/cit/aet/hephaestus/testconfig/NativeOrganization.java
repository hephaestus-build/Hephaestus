package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer.TestDatabase;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Organization for native database tests that open their own connections outside Spring. */
public final class NativeOrganization {
    private NativeOrganization() {}

    public static void seed(TestDatabase database) {
        jdbc(database)
                .update("INSERT INTO organization(id, name, host) VALUES (978000, 'Native', 'native.example.test')");
    }

    public static void workspaces(TestDatabase database, long... ids) {
        jdbc(bind(database)).update("""
                INSERT INTO workspace(id, slug, display_name, account_login, account_type, status)
                SELECT id, 'org-' || id, 'Organization ' || id, 'org-' || id, 'ORG', 'ACTIVE'
                FROM unnest(?::bigint[]) AS id
                """, ids);
    }

    /** One active GitLab connection per workspace. The connection and group take the workspace ID. */
    public static void gitLabConnections(TestDatabase database, long... ids) {
        jdbc(bind(database)).update("""
                WITH server AS (
                    INSERT INTO integration_server(type,server_url) VALUES ('GITLAB','https://gitlab.com')
                    RETURNING id,server_url
                )
                INSERT INTO connection(id,workspace_id,kind,server_id,credentials_associated_data,state,config,
                                       server_url,origin,gitlab_group_id)
                SELECT w.id,w.id,'GITLAB',s.id,w.id::text,'ACTIVE','{"mode":"GITLAB"}',s.server_url,s.server_url,w.id
                FROM unnest(?::bigint[]) AS w(id) CROSS JOIN server s
                """, ids);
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
                INSERT INTO item(id,workspace_id,kind,server_id,source_tool,native_id)
                VALUES (978006,978001,'github.pull_request',978007,'GITHUB','42');
                INSERT INTO item_connection(workspace_id,connection_id,item_id,source_tool,server_id)
                VALUES (978001,978008,978006,'GITHUB',978007)
                """);
    }

    private static JdbcTemplate jdbc(TestDatabase database) {
        return new JdbcTemplate(
                new DriverManagerDataSource(database.jdbcUrl(), database.username(), database.password()));
    }

    public static TestDatabase inWorkspace(TestDatabase app, long workspace) {
        return new TestDatabase(
                app.jdbcUrl() + "%20-c%20hephaestus.owner_workspace=" + workspace, app.username(), app.password());
    }

    public static TestDatabase otherApplication(TestDatabase owner) {
        jdbc(owner).update("INSERT INTO organization(id,name,host) VALUES (978100,'Other','other.example.test')");
        var app = PostgreSQLTestContainer.asApplication(owner);
        return new TestDatabase(
                app.jdbcUrl().split("[?]", 2)[0] + "?options=-c%20hephaestus.organization_id=978100",
                app.username(),
                app.password());
    }

    /** For a service that reads the organization of its caller. */
    public static OrganizationContext context(JdbcTemplate jdbc) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id, host FROM organization WHERE id=978000",
                (row, number) ->
                        new OrganizationContext(row.getLong(1), Objects.requireNonNull(row.getString(2)), true)));
    }

    public static String jdbcUrl(TestDatabase database) {
        return database.jdbcUrl() + "?options=-c%20hephaestus.organization_id=978000";
    }

    /** Bind only connections to the finished copy. Template names come from the unmodified URL. */
    public static TestDatabase bind(TestDatabase database) {
        return new TestDatabase(jdbcUrl(database), database.username(), database.password());
    }
}
