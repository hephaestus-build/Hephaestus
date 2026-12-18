package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.lang.ArchRule;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.integration.core.spi.OrganizationMembershipListener;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamMembershipListener;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.ProviderSync;
import de.tum.cit.aet.hephaestus.workspace.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSummaryQuery;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A provider sync's membership writes take a {@link ProviderSync}, which only {@link ProviderSyncLocks} makes: it holds
 * the person-data keys of every person that the sync may write before it locks a row. An administrator's erasure of a
 * person holds the person's key and then locks the person's and the administrator's account rows. A class that makes a
 * provider sync must therefore lock no account or workspace row itself, and admit no human itself. Otherwise it can
 * hold the administrator's row while it waits for the person's key, and deadlock with that erasure (#6190). A member
 * event handler runs a membership listener, which makes a provider sync in the same transaction, so the same holds for
 * it: a workspace row that it locked first would come before the people's keys and accounts (#6803).
 */
class ProviderSyncLockOrderArchitectureTest extends HephaestusArchitectureTest {

    private static final Set<String> ADMITS_A_HUMAN = Set.of("ensureHuman", "claim");

    private static final DescribedPredicate<JavaClass> MAKES_A_PROVIDER_SYNC =
            new DescribedPredicate<>("make a provider sync or run a membership listener") {
                @Override
                public boolean test(JavaClass input) {
                    return !input.isEquivalentTo(ProviderSyncLocks.class)
                            && input.getMethodCallsFromSelf().stream().anyMatch(call -> {
                                JavaClass owner = call.getTargetOwner();
                                return owner.isEquivalentTo(ProviderSyncLocks.class)
                                        || owner.isEquivalentTo(OrganizationMembershipListener.class)
                                        || owner.isEquivalentTo(TeamMembershipListener.class);
                            });
                }
            };

    private static final DescribedPredicate<JavaMethodCall> LOCKS_AN_ACCOUNT_OR_WORKSPACE_ROW =
            new DescribedPredicate<>("lock an account or workspace row, or admit a human") {
                @Override
                public boolean test(JavaMethodCall call) {
                    JavaClass owner = call.getTargetOwner();
                    String name = call.getName();
                    boolean rowLock = name.startsWith("lock") || name.endsWith("ForUpdate");
                    return owner.isAssignableTo(WorkspaceLocks.class)
                            || (owner.isAssignableTo(WorkspaceRepository.class) && rowLock)
                            || (owner.isAssignableTo(WorkspaceSummaryQuery.class) && rowLock)
                            || (owner.isAssignableTo(AccountRepository.class) && rowLock)
                            || (owner.isAssignableTo(PeopleRegistry.class) && ADMITS_A_HUMAN.contains(name))
                            || (owner.isEquivalentTo(MembershipService.class) && name.equals("accountIdForUser"));
                }
            };

    @Test
    @DisplayName("a class that makes a provider sync or runs a membership listener locks no account or workspace row")
    void shouldLockNoRowBesideAProviderSync() {
        ArchRule rule = noClasses()
                .that(MAKES_A_PROVIDER_SYNC)
                .should()
                .callMethodWhere(LOCKS_AN_ACCOUNT_OR_WORKSPACE_ROW)
                .because("ProviderSyncLocks holds every person's key before any row, as an erasure does, and the"
                        + " workspace before the accounts; a row locked first can deadlock with an erasure"
                        + " (#6190, #6803)");
        rule.check(classes);
    }
}
