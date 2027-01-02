package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnitAccess;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventHandler;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import jakarta.persistence.EntityManager;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Map;
import java.util.function.Function;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.event.EventListener;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Controller;
import org.springframework.stereotype.Service;

/** JDBC statements belong in repositories and pass through the same workspace check as JPA. */
class DeclaredSqlArchTest extends HephaestusArchitectureTest {
    static final DescribedPredicate<JavaClass> JDBC_REPOSITORY = DescribedPredicate.describe(
            "a JDBC repository without an application entry point",
            type -> type.isAnnotatedWith(org.springframework.stereotype.Repository.class)
                    && !type.isMetaAnnotatedWith(Service.class)
                    && !type.isMetaAnnotatedWith(Controller.class)
                    && !type.isAssignableTo(EventHandler.class)
                    && type.getDirectDependenciesFromSelf().stream()
                            .map(dependency -> dependency.getTargetClass())
                            .noneMatch(target -> target.isAssignableTo(JdbcOperations.class)
                                    || target.isAssignableTo(NamedParameterJdbcOperations.class))
                    && !type.getSimpleName().matches(".*(Service|Controller|Handler|Sync)")
                    && type.getMethods().stream().noneMatch(method -> method.isMetaAnnotatedWith(EventListener.class)));

    private static final ArchCondition<JavaClass> CLIENT_OUTSIDE_REPOSITORY =
            new ArchCondition<>("use JdbcClient outside a repository") {
                @Override
                public void check(JavaClass type, ConditionEvents events) {
                    if (JDBC_REPOSITORY.test(type)) return;
                    for (var dependency : type.getDirectDependenciesFromSelf()) {
                        if (dependency.getTargetClass().isAssignableTo(JdbcClient.class))
                            events.add(SimpleConditionEvent.satisfied(type, dependency.getDescription()));
                    }
                }
            };

    @Test
    void shouldAllowOnlyRepositoryQueriesAndRepositoryJdbcClients() {
        var fixtures = DescribedPredicate.<JavaClass>describe(
                "SQL entry fixtures", type -> type.getName().startsWith(DeclaredSqlArchTest.class.getName() + "$"));
        assertThat(checkedSqlOnly(fixtures)
                        .evaluate(classesWithTests)
                        .getFailureReport()
                        .getDetails())
                .anySatisfy(detail -> assertThat(detail).contains("RunsJdbcSql"))
                .anySatisfy(detail -> assertThat(detail).contains("RunsNamedSql"))
                .anySatisfy(detail -> assertThat(detail).contains("RunsClientSql"))
                .anySatisfy(detail -> assertThat(detail).contains("RunsTypedNativeQuery"))
                .anySatisfy(detail -> assertThat(detail).contains("RefersToNativeQuery"))
                .anySatisfy(detail -> assertThat(detail).contains("RunsPlainJdbc"))
                .anySatisfy(detail -> assertThat(detail).contains("MixedRoles"))
                .noneSatisfy(detail -> assertThat(detail).contains("RepositoryClient"))
                .noneSatisfy(detail -> assertThat(detail).contains("QueriesThroughARepository"));
        // The catalog of Plans lies beside the tables it reads. Only it and its stores of the privacy SPI need JDBC.
        var planStores = resideInAPackage(BASE_PACKAGE + ".plans..")
                .and(assignableTo(PersonDataCatalog.class).or(assignableTo(PersonDataCatalog.Store.class)));
        LegacyBoundaryBaseline.assertRuleMatches(
                "mentoring-direct-sql",
                checkedSqlOnly(MentoringModules.CODE.and(not(planStores))),
                classes,
                "Use a Spring Data query or a JDBC repository");
    }

    /** A call of, or a method reference to, an entity manager's native query, whichever overload. */
    private static final ArchCondition<JavaClass> CREATE_NATIVE_QUERY =
            new ArchCondition<>("create a native query of an entity manager") {
                @Override
                public void check(JavaClass type, ConditionEvents events) {
                    for (JavaCodeUnitAccess<?> access : type.getCodeUnitAccessesFromSelf()) {
                        if (access.getTargetOwner().isAssignableTo(EntityManager.class)
                                && access.getName().equals("createNativeQuery"))
                            // noClasses() inverts the condition: each access that meets it is a violation.
                            events.add(SimpleConditionEvent.satisfied(type, access.getDescription()));
                    }
                }
            };

    static ArchRule checkedSqlOnly(DescribedPredicate<JavaClass> subjects) {
        return checkedSqlOnly(subjects, assignableTo(Connection.class).or(assignableTo(Statement.class)));
    }

    static ArchRule checkedSqlOnly(
            DescribedPredicate<JavaClass> subjects, DescribedPredicate<JavaClass> directJdbcTypes) {
        return noClasses()
                .that(subjects)
                .should()
                .dependOnClassesThat()
                .areAssignableTo(JdbcOperations.class)
                .orShould()
                .dependOnClassesThat()
                .areAssignableTo(NamedParameterJdbcOperations.class)
                .orShould(CLIENT_OUTSIDE_REPOSITORY)
                .orShould()
                .dependOnClassesThat(directJdbcTypes)
                .orShould()
                .dependOnClassesThat()
                .areAssignableTo(DataSource.class)
                .orShould(CREATE_NATIVE_QUERY)
                .because("SQL belongs in a Spring Data query or a JDBC repository");
    }

    @SuppressWarnings({"unused", "UnusedNestedClass", "UnusedMethod"}) // Read by ArchUnit only.
    private interface QueriesThroughARepository extends Repository<Object, Long> {
        @Query(value = "SELECT 1", nativeQuery = true)
        int one();
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class RunsNamedSql {
        int one(NamedParameterJdbcTemplate jdbc) {
            Integer one = jdbc.queryForObject("SELECT 1", Map.of(), Integer.class);
            return one == null ? 0 : one;
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    @TestComponent
    @org.springframework.stereotype.Repository
    private static final class RepositoryClient {
        Object one(JdbcClient jdbc) {
            return jdbc.sql("SELECT 1").query().singleValue();
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    @TestComponent
    @org.springframework.stereotype.Repository
    @Service
    private static final class MixedRoles {
        Object one(JdbcClient jdbc) {
            return jdbc.sql("SELECT 1").query().singleValue();
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class RunsClientSql {
        Object one(JdbcClient jdbc) {
            return jdbc.sql("SELECT 1").query().singleValue();
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class RunsTypedNativeQuery {
        Object one(EntityManager entities) {
            return entities.createNativeQuery("SELECT 1", Long.class).getSingleResult();
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class RefersToNativeQuery {
        Function<String, jakarta.persistence.Query> query(EntityManager entities) {
            return entities::createNativeQuery;
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class RunsPlainJdbc {
        boolean run(Connection connection, String table) throws SQLException {
            try (var statement = connection.createStatement()) {
                return statement.execute("SELECT * FROM " + table);
            }
        }
    }

    @SuppressWarnings("unused") // Read by ArchUnit only.
    private static final class RunsJdbcSql {
        int one(JdbcTemplate jdbc) {
            Integer one = jdbc.queryForObject("SELECT 1", Integer.class);
            return one == null ? 0 : one;
        }
    }
}
