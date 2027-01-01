package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import java.lang.reflect.Method;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Data of a tool is written only while its connection stays as it is. {@link ConnectionLocks} is the one place that
 * decides this, for every tool: it compares the connection under the locks that the end of a connection waits for.
 */
class ConnectionWriteGuardArchitectureTest extends HephaestusArchitectureTest {

    private static final Set<String> GUARD_QUERIES = Set.of(
            "lockGrant",
            "lockActiveGrants",
            "shareGrant",
            "tryShareGrant",
            "shareStored",
            "lockMonitorSource",
            "lockRepositoryAnswer");

    private static final Set<String> LIFECYCLE_LOCKS = Set.of("acquireLifecycleLock", "findAndLockLifecycleConnection");

    @Test
    @DisplayName("only ConnectionLocks asks the database whether a write of a connection is admitted")
    void shouldAskForAWriteOnlyThroughConnectionLocks() {
        noClasses()
                .that()
                .areNotAssignableTo(ConnectionLocks.class)
                .should()
                .callMethodWhere(callsConnectionRepository(GUARD_QUERIES))
                .because("a second guard would compare less, or lock in another order")
                .check(classes);
    }

    @Test
    @DisplayName("no tool and no reader of its data locks a connection itself")
    void shouldLockAConnectionOnlyInConnection() {
        noClasses()
                .that()
                .resideOutsideOfPackages(
                        "..context.connections.connection..",
                        "..context.connections.cleanup..",
                        "..context.sync.inbox..")
                .should()
                .callMethodWhere(callsConnectionRepository(LIFECYCLE_LOCKS))
                .because("a lock without the comparison of ConnectionLocks admits a write of an ended connection")
                .check(classes);
    }

    private static DescribedPredicate<JavaMethodCall> callsConnectionRepository(Set<String> methods) {
        assertThat(ConnectionRepository.class.getMethods())
                .as("a renamed query must keep its place in this rule")
                .extracting(Method::getName)
                .containsAll(methods);
        return DescribedPredicate.describe(
                "call ConnectionRepository " + methods,
                call -> call.getTargetOwner().isAssignableTo(ConnectionRepository.class)
                        && methods.contains(call.getName()));
    }
}
