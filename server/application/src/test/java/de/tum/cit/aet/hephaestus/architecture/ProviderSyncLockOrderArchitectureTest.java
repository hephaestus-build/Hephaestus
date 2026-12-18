package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.lang.ArchRule;
import de.tum.cit.aet.hephaestus.workspace.ProviderSync;
import de.tum.cit.aet.hephaestus.workspace.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLocks;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A provider sync's membership writes take a {@link ProviderSync}, which only {@link ProviderSyncLocks} makes: it holds
 * the people's person-data fences and then locks the workspace, in the order that an erasure takes them. A class that
 * makes one must not lock a workspace itself, or it holds the workspace while the entry waits for a person, and
 * deadlocks with that person's erasure (#6190).
 */
class ProviderSyncLockOrderArchitectureTest extends HephaestusArchitectureTest {

    private static final DescribedPredicate<JavaClass> MAKES_A_PROVIDER_SYNC =
            new DescribedPredicate<>("make a provider sync") {
                @Override
                public boolean test(JavaClass input) {
                    return !input.isEquivalentTo(ProviderSyncLocks.class)
                            && input.getMethodCallsFromSelf().stream()
                                    .anyMatch(call -> call.getTargetOwner().isEquivalentTo(ProviderSyncLocks.class));
                }
            };

    private static final DescribedPredicate<JavaMethodCall> LOCKS_A_WORKSPACE =
            new DescribedPredicate<>("lock a workspace") {
                @Override
                public boolean test(JavaMethodCall call) {
                    JavaClass owner = call.getTargetOwner();
                    String name = call.getName();
                    return owner.isAssignableTo(WorkspaceLocks.class)
                            || (owner.isAssignableTo(WorkspaceRepository.class)
                                    && (name.startsWith("lock") || name.endsWith("ForUpdate")));
                }
            };

    @Test
    @DisplayName("a class that makes a provider sync locks no workspace itself")
    void shouldLockNoWorkspaceBesideAProviderSync() {
        ArchRule rule = noClasses()
                .that(MAKES_A_PROVIDER_SYNC)
                .should()
                .callMethodWhere(LOCKS_A_WORKSPACE)
                .because("ProviderSyncLocks holds the people before it locks the workspace, as an erasure does; a"
                        + " workspace lock taken first deadlocks with a person's erasure (#6190)");
        rule.check(classes);
    }
}
