package de.tum.cit.aet.hephaestus.core.database;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackFlag;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackFlagRepository;
import de.tum.cit.aet.hephaestus.practices.feedback.FlagCorrections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.aopalliance.intercept.MethodInterceptor;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.jpa.repository.support.JpaRepositoryFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.persistenceunit.PersistenceManagedTypes;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;

@Tag("database")
class FeedbackFlagDatabaseTest {
    private static final long WS = 978001;
    private static final long READER = 978003;
    private static final long LATER_ADMIN = 978007;
    private static final long INSTANCE_ADMIN = 978008;
    private static final UUID RESULT = UUID.fromString("00000000-0000-0000-0000-000000978021");
    private static final UUID PROBLEM = UUID.fromString("00000000-0000-0000-0000-000000978031");
    private static final UUID SIBLING = UUID.fromString("00000000-0000-0000-0000-000000978032");
    private static final UUID FLAG = UUID.fromString("00000000-0000-0000-0000-000000978061");
    private static final String INSERT_FLAG = """
        INSERT INTO feedback_flag(id,workspace_id,feedback_id,created_at,reader_count)
        VALUES(:id,978001,'00000000-0000-0000-0000-000000978041',now(),1)
        """;

    @Test
    void shouldAgreeOnTheCorrectionScopeForEveryReaderAndBasis() {
        var db = NativePracticeFixture.resultParent("prod");
        PracticeMigrationFixture.execute(db, "BEGIN;" + NativePracticeFixture.insertResult("NOT_MET", "NULL") + """
            ;
            INSERT INTO problem(id,workspace_id,result_id,position,severity,summary,explanation,citations,basis)
            SELECT child.id,978001,'00000000-0000-0000-0000-000000978021',child.position,'MINOR',
                'Missing purpose','Describe the purpose.','[{"sourcePath":"description.md","quote":"Retry"}]','{}'
            FROM (VALUES ('00000000-0000-0000-0000-000000978031'::uuid,0),
                         ('00000000-0000-0000-0000-000000978032'::uuid,1)) child(id,position);
            INSERT INTO account(id,display_name,status) VALUES
                (978007,'Later administrator','ACTIVE'),(978008,'Instance administrator','ACTIVE');
            INSERT INTO membership(workspace_id,account_id,role) VALUES(978001,978008,'MEMBER');
            UPDATE membership SET role='OWNER',role_source='PERSON' WHERE workspace_id=978001 AND account_id=978003;
            INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,body,
                created_at,delivered_at)
            VALUES('00000000-0000-0000-0000-000000978041',978001,'00000000-0000-0000-0000-000000978011',
                978006,978003,'ON_WORK','DELIVERED','Explain the purpose.',now(),now());
            INSERT INTO feedback_basis(id,workspace_id,feedback_id,result_id,problem_id,person_account_id,ordinal)
            VALUES(gen_random_uuid(),978001,'00000000-0000-0000-0000-000000978041',
                '00000000-0000-0000-0000-000000978021','00000000-0000-0000-0000-000000978031',978003,0);
            COMMIT
            """);
        var source = new DriverManagerDataSource(db.jdbcUrl(), db.username(), db.password());
        var jdbc = JdbcClient.create(source);
        jdbc.sql(INSERT_FLAG).param("id", FLAG).update();
        jdbc.sql("INSERT INTO feedback_flag_reader(flag_id,workspace_id,account_id) VALUES" + " (:id,:ws,:reader)")
                .param("id", FLAG)
                .param("ws", WS)
                .param("reader", READER)
                .update();
        // The database tier starts only the repository that owns the correction query.
        var factory = new LocalContainerEntityManagerFactoryBean();
        factory.setDataSource(source);
        factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
        factory.setManagedTypes(PersistenceManagedTypes.of(FeedbackFlag.class.getName()));
        factory.afterPropertiesSet();
        try (var entities = Objects.requireNonNull(factory.getObject()).createEntityManager()) {
            var flags = new JpaRepositoryFactory(entities).getRepository(FeedbackFlagRepository.class);
            assertCorrectionScopes(jdbc, flags);
        } finally {
            factory.destroy();
        }
    }

    private static void assertCorrectionScopes(JdbcClient jdbc, FeedbackFlagRepository flags) {
        var corrections = new FlagCorrections(flags);
        assertScope(
                jdbc,
                corrections,
                READER,
                List.of(RESULT),
                List.of(PROBLEM),
                new FlagCorrections.CorrectionScope(RESULT, PROBLEM));
        jdbc.sql("DELETE FROM feedback_basis WHERE workspace_id=:ws AND result_id=:result")
                .param("ws", WS)
                .param("result", RESULT)
                .update();
        jdbc.sql("""
            INSERT INTO feedback_basis(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)
            VALUES(gen_random_uuid(),:ws,'00000000-0000-0000-0000-000000978041',:result,:reader,0)
            """)
                .param("ws", WS)
                .param("result", RESULT)
                .param("reader", READER)
                .update();
        assertScope(
                jdbc,
                corrections,
                READER,
                List.of(RESULT),
                List.of(PROBLEM, SIBLING),
                new FlagCorrections.CorrectionScope(RESULT, null));

        jdbc.sql("INSERT INTO membership(workspace_id,account_id,role) VALUES(:ws,:reader,'ADMIN')")
                .param("ws", WS)
                .param("reader", LATER_ADMIN)
                .update();
        assertScope(jdbc, corrections, LATER_ADMIN, List.of(), List.of());
        jdbc.sql("INSERT INTO feedback_flag_reader(flag_id,workspace_id,account_id) VALUES" + " (:id,:ws,:reader)")
                .param("id", FLAG)
                .param("ws", WS)
                .param("reader", INSTANCE_ADMIN)
                .update();
        assertScope(jdbc, corrections, INSTANCE_ADMIN, List.of(), List.of());
        jdbc.sql("DELETE FROM membership WHERE workspace_id=:ws AND account_id=:reader")
                .param("ws", WS)
                .param("reader", INSTANCE_ADMIN)
                .update();
        assertScope(jdbc, corrections, INSTANCE_ADMIN, List.of(), List.of());

        // A caller can pass a role check before losing access. The next correction read has its own check.
        assertThat(jdbc.sql("SELECT public.is_active_workspace_administrator(:ws,:reader)")
                        .param("ws", WS)
                        .param("reader", READER)
                        .query(Boolean.class)
                        .single())
                .isTrue();
        var demotionAtRead = new ProxyFactory(flags);
        demotionAtRead.addAdvice((MethodInterceptor) invocation -> {
            if (invocation.getMethod().getName().equals("findFlags")) setRole(jdbc, "MEMBER");
            return invocation.proceed();
        });
        var concurrent = new FlagCorrections((FeedbackFlagRepository) demotionAtRead.getProxy());
        assertThat(concurrent.flags(WS, READER, RESULT)).isEmpty();
        assertScope(jdbc, corrections, READER, List.of(), List.of());
        setRole(jdbc, "ADMIN");
        assertScope(
                jdbc,
                corrections,
                READER,
                List.of(RESULT),
                List.of(PROBLEM, SIBLING),
                new FlagCorrections.CorrectionScope(RESULT, null));
        jdbc.sql("UPDATE feedback_flag SET withdrawn_at=now() WHERE id=:id")
                .param("id", FLAG)
                .update();
        assertScope(jdbc, corrections, READER, List.of(), List.of());
    }

    @Test
    void shouldAllowOnlyOneActiveFlagPerFeedback() {
        var db = NativePracticeFixture.feedbackParent("prod");
        var jdbc = JdbcClient.create(new DriverManagerDataSource(db.jdbcUrl(), db.username(), db.password()));
        jdbc.sql(INSERT_FLAG).param("id", FLAG).update();
        UUID replacement = UUID.randomUUID();
        assertThatThrownBy(() -> jdbc.sql(INSERT_FLAG).param("id", replacement).update())
                .isInstanceOf(DuplicateKeyException.class);
        jdbc.sql("UPDATE feedback_flag SET withdrawn_at=now() WHERE id=:id")
                .param("id", FLAG)
                .update();
        assertThat(jdbc.sql(INSERT_FLAG).param("id", replacement).update()).isEqualTo(1);
    }

    private static void setRole(JdbcClient jdbc, String role) {
        jdbc.sql("UPDATE membership SET role=:role WHERE workspace_id=:ws AND account_id=:reader")
                .param("role", role)
                .param("ws", WS)
                .param("reader", READER)
                .update();
    }

    private static void assertScope(
            JdbcClient jdbc,
            FlagCorrections corrections,
            long reader,
            List<UUID> results,
            List<UUID> problems,
            FlagCorrections.CorrectionScope... bases) {
        assertThat(corrections.inCorrection(WS, reader, List.of(RESULT))).containsExactlyInAnyOrder(bases);
        assertThat(corrections.latest(WS, reader, List.of(RESULT)).keySet()).containsExactlyInAnyOrder(bases);
        assertThat(corrections.flags(WS, reader, RESULT)).hasSize(bases.length == 0 ? 0 : 1);
        assertThat(jdbc.sql("SELECT r.id FROM result r WHERE r.workspace_id=:ws AND r.id=:result AND "
                                + FlagCorrections.RESULT_IN_CORRECTION)
                        .param("ws", WS)
                        .param("result", RESULT)
                        .param("readerAccountId", reader)
                        .query(UUID.class)
                        .list())
                .containsExactlyElementsOf(results);
        assertThat(jdbc.sql(
                                "SELECT child.id FROM problem child WHERE child.workspace_id=:ws AND child.result_id=:result AND "
                                        + FlagCorrections.PROBLEM_IN_CORRECTION + " ORDER BY child.position")
                        .param("ws", WS)
                        .param("result", RESULT)
                        .param("readerAccountId", reader)
                        .query(UUID.class)
                        .list())
                .containsExactlyElementsOf(problems);
    }
}
