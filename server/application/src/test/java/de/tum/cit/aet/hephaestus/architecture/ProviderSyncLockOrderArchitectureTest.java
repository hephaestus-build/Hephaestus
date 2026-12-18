package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import de.tum.cit.aet.hephaestus.core.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.core.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.integration.core.spi.OrganizationMembershipListener;
import de.tum.cit.aet.hephaestus.integration.core.spi.TeamMembershipListener;
import de.tum.cit.aet.hephaestus.workspace.MembershipService;
import de.tum.cit.aet.hephaestus.workspace.ProviderSync;
import de.tum.cit.aet.hephaestus.workspace.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.workspace.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSummaryQuery;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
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

    private static final Set<String> COPY_FENCE_WAITS =
            Set.of("holdForCapture", "holdForErasure", "holdForErasureInRequest");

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

    /**
     * Every writer waits for the copy fence before it locks a workspace row, and locks workspace rows before account
     * rows: the order that {@link ProviderSyncLocks} states. A member sync holds the workspace and then waits for the
     * accounts that it lists, and an erasure holds the copy fence while it waits for a person's key. A method that takes
     * them in another order can close a cycle with them. The rule sees a lock in the method itself, or in a method that
     * one of its calls runs. The claim of an unclaimed account and the team mentor run did so (#6803). Two locks on one
     * line are not ordered here, and a try-lock never waits.
     */
    @Test
    @DisplayName("a method locks no workspace row after an account row")
    void shouldLockWorkspaceRowsBeforeAccountRows() {
        methods()
                .should(takeNoLockAfter(
                        "an account row",
                        call -> locks(call, AccountRepository.class),
                        "a workspace row",
                        call -> locks(call, WorkspaceRepository.class)))
                .because("a member sync holds the workspace and then waits for the account rows (#6803)")
                .check(classes);
    }

    @Test
    @DisplayName("a method waits for the copy fence before it locks a workspace row")
    void shouldWaitForTheCopyFenceBeforeAWorkspaceRow() {
        methods()
                .should(takeNoLockAfter(
                        "a workspace row",
                        call -> locks(call, WorkspaceRepository.class),
                        "a wait for the copy fence",
                        ProviderSyncLockOrderArchitectureTest::waitsForTheCopyFence))
                .because("an erasure holds the copy fence while it waits for a person's key, and a member sync holds"
                        + " that key while it waits for the workspace (#6803)")
                .check(classes);
    }

    private static ArchCondition<JavaMethod> takeNoLockAfter(
            String first, Predicate<JavaMethodCall> firstLock, String later, Predicate<JavaMethodCall> laterLock) {
        return new ArchCondition<>("take no " + later + " after " + first) {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                int firstLine = method.getMethodCallsFromSelf().stream()
                        .filter(firstLock)
                        .mapToInt(JavaMethodCall::getLineNumber)
                        .min()
                        .orElse(Integer.MAX_VALUE);
                method.getMethodCallsFromSelf().stream()
                        .filter(call -> call.getLineNumber() > firstLine && laterLock.test(call))
                        .forEach(call -> events.add(SimpleConditionEvent.violated(
                                method,
                                call.getDescription() + " takes " + later + " after " + first + " of line "
                                        + firstLine)));
            }
        };
    }

    /** Whether the call waits for the copy fence, or runs a method that does. */
    private static boolean waitsForTheCopyFence(JavaMethodCall call) {
        return copyFenceWait(call)
                || runs(call).anyMatch(method -> method.getMethodCallsFromSelf().stream()
                        .anyMatch(ProviderSyncLockOrderArchitectureTest::copyFenceWait));
    }

    private static boolean copyFenceWait(JavaMethodCall call) {
        return call.getTargetOwner().isAssignableTo(PersonDataCopyFence.class)
                && COPY_FENCE_WAITS.contains(call.getName());
    }

    /** Whether the call row-locks the repository's table, or runs a method that does. */
    private static boolean locks(JavaMethodCall call, Class<?> repository) {
        return rowLock(call, repository)
                || runs(call).anyMatch(method -> method.getMethodCallsFromSelf().stream()
                        .anyMatch(inner -> rowLock(inner, repository)));
    }

    private static boolean rowLock(JavaMethodCall call, Class<?> repository) {
        String name = call.getName();
        return call.getTargetOwner().isAssignableTo(repository)
                && (name.startsWith("lock")
                        || name.startsWith("tryLock")
                        || name.contains("ForUpdate")
                        || name.contains("ForShare"));
    }

    /** The production methods that the call can run: the target and its overrides in the target's subclasses. */
    private static Stream<JavaMethod> runs(JavaMethodCall call) {
        JavaClass owner = call.getTargetOwner();
        if (!owner.getPackageName().startsWith(BASE_PACKAGE)) return Stream.empty();
        List<String> parameters = call.getTarget().getRawParameterTypes().stream()
                .map(JavaClass::getName)
                .toList();
        return Stream.concat(Stream.of(owner), owner.getAllSubclasses().stream())
                .filter(HephaestusArchitectureTest::inProduction)
                .flatMap(type -> type.getMethods().stream())
                .filter(method -> method.getName().equals(call.getName())
                        && method.getRawParameterTypes().stream()
                                .map(JavaClass::getName)
                                .toList()
                                .equals(parameters));
    }
}
