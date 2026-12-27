package de.tum.cit.aet.hephaestus.platform.persistence;

import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.column;
import static de.tum.cit.aet.hephaestus.platform.persistence.PracticeMigrationFixture.execute;
import static org.assertj.core.api.Assertions.assertThat;

import java.sql.DriverManager;
import liquibase.Liquibase;
import liquibase.database.DatabaseFactory;
import liquibase.database.jvm.JdbcConnection;
import liquibase.resource.ClassLoaderResourceAccessor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("database")
class MemberViewDatabaseTest {
    private static final String CHANGELOG = "-refactor-activity-member-views.xml";

    @ParameterizedTest
    @ValueSource(strings = {"prod", "dev"})
    void shouldShowEarlierMembershipsButConcealNamesDuringAndAfterErasure(String context) throws Exception {
        var database = PracticeMigrationFixture.historyBefore(context, CHANGELOG);
        execute(database, """
            INSERT INTO account(id,display_name,status,feedback_delivery_enabled) VALUES
                (994501,'Member','ACTIVE',false), (994502,'Former member','DELETING',true),
                (994503,'Contributor','DELETED',true);
            INSERT INTO membership(workspace_id,account_id,hidden,left_at,never_joined) VALUES
                (992101,994501,false,NULL,false), (992101,994502,true,now(),false), (992101,994503,true,now(),true)
            """);
        String accounts = """
            SELECT row_to_json(a)::text FROM account_view a
            WHERE account_id BETWEEN 994501 AND 994503 ORDER BY account_id
            """;
        var before = column(database, accounts);
        assertThat(before).hasSize(3);
        try (var connection =
                        DriverManager.getConnection(database.jdbcUrl(), database.username(), database.password());
                var liquibase = new Liquibase(
                        "db/master.xml",
                        new ClassLoaderResourceAccessor(),
                        DatabaseFactory.getInstance()
                                .findCorrectDatabaseImplementation(new JdbcConnection(connection)))) {
            PracticeMigrationFixture.upgradeOnly(liquibase, context, CHANGELOG);
            assertThat(column(database, """
                SELECT concat_ws('|',m.account_id,m.is_current,m.has_joined,m.hidden,coalesce(a.display_name,'-'))
                FROM member_view m JOIN account_view a USING (account_id)
                WHERE m.workspace_id=992101 AND m.account_id BETWEEN 994501 AND 994503 ORDER BY m.account_id
                """))
                    .containsExactly("994501|t|t|f|Member", "994502|f|t|t|-", "994503|f|f|t|-");
            assertThat(column(database, """
                SELECT relname FROM pg_class WHERE relnamespace='public'::regnamespace
                AND relname IN ('member_view','account_view') AND 'security_invoker=true'=ANY(reloptions)
                """)).containsExactlyInAnyOrder("member_view", "account_view");
            PracticeMigrationFixture.rollbackOnly(liquibase, context, CHANGELOG);
            assertThat(column(database, accounts)).isEqualTo(before);
            assertThat(column(database, "SELECT relname FROM pg_class WHERE oid=to_regclass('public.member_view')"))
                    .isEmpty();
        }
    }
}
