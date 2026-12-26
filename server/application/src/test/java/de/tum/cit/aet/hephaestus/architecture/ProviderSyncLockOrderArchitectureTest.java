package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaCodeUnitAccess;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.PeopleRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.InstalledAccounts;
import de.tum.cit.aet.hephaestus.connections.connection.ProviderResourceRegistrations;
import de.tum.cit.aet.hephaestus.connections.connection.SourceProviderNamespaces;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceOrganizationMembershipAdapter;
import de.tum.cit.aet.hephaestus.work.scm.workspace.adapter.WorkspaceTeamMembershipAdapter;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSync;
import de.tum.cit.aet.hephaestus.workspaces.ProviderSyncLocks;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.AccountWorkspaces;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A provider sync's membership writes take a {@link ProviderSync}, which only {@link ProviderSyncLocks} makes: it holds
 * the person-data keys of every person that the sync may write before it locks a row. An administrator's erasure of a
 * person holds the person's key and then locks the person's and the administrator's account rows. A class that makes a
 * provider sync must therefore lock no account or workspace row itself, and admit no human itself. Otherwise it can
 * hold the administrator's row while it waits for the person's key, and deadlock with that erasure (#6190). A member
 * event handler runs a membership adapter, which makes a provider sync in the same transaction, so the same holds for
 * it: a workspace row that it locked first would come before the people's keys and accounts (#6803).
 */
class ProviderSyncLockOrderArchitectureTest extends HephaestusArchitectureTest {

    private static final Set<String> ADMITS_A_HUMAN = Set.of("ensureHuman", "claim");

    private static final String IDENTITY_KEY_LOCK = "de.tum.cit.aet.hephaestus.accounts.auth.IdentityKeyLock";

    private static final Set<String> HOLDS_KEYS = Set.of("holdBeforeEnsuring", "ensureHuman", "claim");

    private static final Set<String> CONNECTION_LOCKS =
            Set.of("acquireLifecycleLock", "findAndLockLifecycleConnection");

    /** {@code tryShare} never waits, so it has no place in the order. */
    private static final Set<String> GRANT_LOCKS = Set.of("hold", "holdActive", "share", "shareStored");

    private static final Set<String> NAMESPACE_WAITS = Set.of("holdBeforeConnection", "ensure");

    private static final Set<String> LIFECYCLE_ACTIVATIONS = Set.of("connect", "connectNew");

    private static final Set<String> ACTIVATIONS = Set.of("withInstallation", "withToken");

    private static final Set<String> LOCKS_ITS_WORKSPACE =
            Set.of("lockForOrganization", "renameAccount", "close", "reopen");

    private static final Set<String> COPY_FENCE_WAITS =
            Set.of("holdForCapture", "holdForErasure", "holdForErasureInRequest");

    private static final DescribedPredicate<JavaClass> MAKES_A_PROVIDER_SYNC =
            new DescribedPredicate<>("make a provider sync or run a membership adapter") {
                @Override
                public boolean test(JavaClass input) {
                    return !input.isEquivalentTo(ProviderSyncLocks.class)
                            && input.getMethodCallsFromSelf().stream().anyMatch(call -> {
                                JavaClass owner = call.getTargetOwner();
                                return owner.isEquivalentTo(ProviderSyncLocks.class)
                                        || owner.isEquivalentTo(WorkspaceOrganizationMembershipAdapter.class)
                                        || owner.isEquivalentTo(WorkspaceTeamMembershipAdapter.class);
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
                            || (owner.isAssignableTo(AccountWorkspaces.class) && LOCKS_ITS_WORKSPACE.contains(name))
                            || (owner.isAssignableTo(WorkspaceRepository.class) && rowLock)
                            || (owner.isAssignableTo(WorkspaceSummaryQuery.class) && rowLock)
                            || (owner.isAssignableTo(AccountRepository.class) && rowLock)
                            || (owner.isAssignableTo(PeopleRegistry.class) && ADMITS_A_HUMAN.contains(name))
                            || (owner.isEquivalentTo(MembershipService.class) && name.equals("accountIdForUser"));
                }
            };

    @Test
    @DisplayName("a class that makes a provider sync or runs a membership adapter locks no account or workspace row")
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
     * The order that {@link ProviderSyncLocks} states: the copy fence, then person keys, then workspace rows, then
     * account rows. An erasure admission holds the copy fence while it waits for a person's key, and a member sync holds
     * keys and the workspace while it waits for the accounts that it lists. A method that takes two of them in the other
     * order can close a cycle with them (#6803). Each rule sees a lock that the method takes, by a call or a method
     * reference, itself or in a method that one of its calls runs, and the named entry points of keys, provider syncs,
     * namespace registrations and connection activations. It orders locks by line, not by path: two locks on one line,
     * a lock on a branch that does not run, or two branches of a callee, are not ordered here. A try-lock of the copy
     * fence never waits. The rules are a ratchet, not a proof.
     */
    @Test
    @DisplayName("a method locks no workspace row after an account row")
    void shouldLockWorkspaceRowsBeforeAccountRows() {
        methods()
                .should(takeNoLockAfter(
                        "an account row lock",
                        access -> locks(access, AccountRepository.class),
                        "workspace row lock",
                        ProviderSyncLockOrderArchitectureTest::locksAWorkspace))
                .because("a member sync holds the workspace and then waits for the account rows (#6803)")
                .check(classes);
    }

    @Test
    @DisplayName("a method waits for the copy fence before it locks a workspace row")
    void shouldWaitForTheCopyFenceBeforeAWorkspaceRow() {
        methods()
                .should(waitForTheCopyFenceBefore(
                        "a workspace row lock", ProviderSyncLockOrderArchitectureTest::locksAWorkspace))
                .because("an erasure holds the copy fence while it waits for a person's key, and a member sync holds"
                        + " that key while it waits for the workspace (#6803)")
                .check(classes);
    }

    @Test
    @DisplayName("a method waits for the copy fence before it holds a person's key")
    void shouldWaitForTheCopyFenceBeforeAPersonsKey() {
        methods()
                .should(waitForTheCopyFenceBefore(
                        "a person's key", ProviderSyncLockOrderArchitectureTest::holdsAPersonsKey))
                .because("an erasure admission holds the copy fence and then waits for the person's key (#6803)")
                .check(classes);
    }

    @Test
    @DisplayName("a method waits for the copy fence before it locks a connection row")
    void shouldWaitForTheCopyFenceBeforeAConnectionRow() {
        methods()
                .should(waitForTheCopyFenceBefore(
                        "a connection row lock", ProviderSyncLockOrderArchitectureTest::locksAConnection))
                .because("an erasure holds the copy fence while it waits for a person's key, and a member sync holds"
                        + " that key while it waits for the connection")
                .check(classes);
    }

    /** A callee that registers a provider instance, which ends its own fence hold, and then holds a person's key. */
    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class KeyAfterARegistration {
        private final IdentityProviderLookup.Registration namespaces;
        private final Removals removals;

        KeyAfterARegistration(IdentityProviderLookup.Registration namespaces, Removals removals) {
            this.namespaces = namespaces;
            this.removals = removals;
        }

        boolean holdAKey(IdentityProviderType type, String serverUrl, long accountId) {
            namespaces.registerIdentityProvider(type, serverUrl);
            return removals.holdForAccount(accountId, Removals.AccountWrite.CONTENT);
        }
    }

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class FenceAfterACalleesKey {
        private final KeyAfterARegistration callee;
        private final SourceProviderNamespaces sources;
        private final IdentityProviderLookup.Registration namespaces;

        FenceAfterACalleesKey(
                KeyAfterARegistration callee,
                SourceProviderNamespaces sources,
                IdentityProviderLookup.Registration namespaces) {
            this.sources = sources;
            this.callee = callee;
            this.namespaces = namespaces;
        }

        void waitsAfterTheKey(IdentityProviderType type, String serverUrl, long accountId) {
            callee.holdAKey(type, serverUrl, accountId);
            namespaces.registerIdentityProvider(type, serverUrl);
        }

        void tookTheFenceFirst(IdentityProviderType type, String serverUrl, long accountId) {
            sources.holdBeforeConnection();
            callee.holdAKey(type, serverUrl, accountId);
            namespaces.registerIdentityProvider(type, serverUrl);
        }
    }

    @Test
    @DisplayName("a callee's fence wait before its key hold does not exempt its caller's later wait")
    void shouldSeeAKeyThatACalleeHoldsAfterItsOwnFenceWait() {
        JavaClasses fixtures =
                new ClassFileImporter().importClasses(KeyAfterARegistration.class, FenceAfterACalleesKey.class);

        List<String> violations = methods()
                .should(waitForTheCopyFenceBefore(
                        "a person's key", ProviderSyncLockOrderArchitectureTest::holdsAPersonsKey))
                .evaluate(fixtures)
                .getFailureReport()
                .getDetails();

        assertThat(violations)
                .singleElement(InstanceOfAssertFactories.STRING)
                .contains("waitsAfterTheKey")
                .contains("registerIdentityProvider");
    }

    /**
     * A copy fence wait after the first lock is a violation, unless the method took the copy fence itself before that
     * lock: it holds the fence then, so a later wait returns at once. Only a hold that the method takes directly counts.
     * A callee's wait can end with the callee's own transaction (REQUIRES_NEW), or never happen (a transition that
     * activates nothing), so it would exempt a later wait that still blocks.
     */
    private static ArchCondition<JavaMethod> waitForTheCopyFenceBefore(
            String first, Predicate<JavaCodeUnitAccess<?>> firstLock) {
        return new ArchCondition<>("wait for the copy fence before " + first) {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                int lock = firstLine(method, firstLock);
                if (firstLine(method, ProviderSyncLockOrderArchitectureTest::holdsTheCopyFence) < lock) return;
                accesses(method)
                        .filter(access -> access.getLineNumber() > lock && waitsForTheCopyFence(access))
                        .forEach(access -> events.add(SimpleConditionEvent.violated(
                                method,
                                access.getDescription() + " is a copy fence wait after " + first + " of line "
                                        + lock)));
            }
        };
    }

    private static ArchCondition<JavaMethod> takeNoLockAfter(
            String first,
            Predicate<JavaCodeUnitAccess<?>> firstLock,
            String later,
            Predicate<JavaCodeUnitAccess<?>> laterLock) {
        return new ArchCondition<>("take no " + later + " after " + first) {
            @Override
            public void check(JavaMethod method, ConditionEvents events) {
                int firstLine = firstLine(method, firstLock);
                accesses(method)
                        .filter(access -> access.getLineNumber() > firstLine && laterLock.test(access))
                        .forEach(access -> events.add(SimpleConditionEvent.violated(
                                method,
                                access.getDescription() + " is a " + later + " after " + first + " of line "
                                        + firstLine)));
            }
        };
    }

    /** The methods that the code unit calls or references. */
    private static Stream<JavaCodeUnitAccess<?>> accesses(JavaCodeUnit unit) {
        return Stream.concat(unit.getMethodCallsFromSelf().stream(), unit.getMethodReferencesFromSelf().stream());
    }

    /** A hold of the copy fence that the calling method takes in its own transaction. */
    private static boolean holdsTheCopyFence(JavaCodeUnitAccess<?> access) {
        JavaClass owner = access.getTargetOwner();
        String name = access.getName();
        return (owner.isAssignableTo(PersonDataCopyFence.class) && COPY_FENCE_WAITS.contains(name))
                || (owner.isEquivalentTo(SourceProviderNamespaces.class) && name.equals("holdBeforeConnection"));
    }

    /** Whether the access waits for the copy fence, or runs a method that does. */
    private static boolean waitsForTheCopyFence(JavaCodeUnitAccess<?> access) {
        return reaches(access, ProviderSyncLockOrderArchitectureTest::copyFenceWait);
    }

    /**
     * Whether the access holds a person's key through the write fence, or runs a method that holds one before it takes
     * the copy fence itself. A method that takes the copy fence first, such as a mentor attempt's prepare, holds the
     * fence already when a later step of its caller asks for it again. A wait in a callee does not count, as in
     * {@link #waitForTheCopyFenceBefore}.
     */
    private static boolean holdsAPersonsKey(JavaCodeUnitAccess<?> access) {
        return keyHold(access)
                || runs(access)
                        .anyMatch(method -> firstLine(method, ProviderSyncLockOrderArchitectureTest::keyHold)
                                < firstLine(method, ProviderSyncLockOrderArchitectureTest::holdsTheCopyFence));
    }

    /**
     * A wait for the copy fence, or an entry point that waits for it before it returns: a namespace registration, or a
     * connection activation. The entry points are named because their wait sits two or three calls deep.
     */
    private static boolean copyFenceWait(JavaCodeUnitAccess<?> access) {
        JavaClass owner = access.getTargetOwner();
        String name = access.getName();
        return (owner.isAssignableTo(PersonDataCopyFence.class) && COPY_FENCE_WAITS.contains(name))
                || owner.isAssignableTo(IdentityProviderLookup.Registration.class)
                || (owner.isEquivalentTo(SourceProviderNamespaces.class) && NAMESPACE_WAITS.contains(name))
                || (owner.isEquivalentTo(ConnectionLifecycle.class) && LIFECYCLE_ACTIVATIONS.contains(name))
                || (owner.isEquivalentTo(InstalledAccounts.class) && name.equals("connect"))
                || (owner.isAssignableTo(ConnectionProvisioning.class) && ACTIVATIONS.contains(name));
    }

    /**
     * A hold of a person's key: a {@code hold} of {@link Removals}, or an entry point that holds keys before it returns.
     * The entry points are named because their fence sits two or three calls deep, beyond the one call that the rules
     * follow.
     */
    private static boolean keyHold(JavaCodeUnitAccess<?> access) {
        JavaClass owner = access.getTargetOwner();
        String name = access.getName();
        return (owner.isAssignableTo(Removals.class) && name.startsWith("hold"))
                || owner.getName().equals(IDENTITY_KEY_LOCK)
                || (owner.isAssignableTo(PeopleRegistry.class) && HOLDS_KEYS.contains(name))
                || (owner.isEquivalentTo(ProviderSyncLocks.class) && name.startsWith("lock"));
    }

    /** A workspace row lock, or a provider sync's lock, which locks the workspace two calls deep. */
    private static boolean workspaceLock(JavaCodeUnitAccess<?> access) {
        return rowLock(access, WorkspaceRepository.class)
                || (access.getTargetOwner().isAssignableTo(AccountWorkspaces.class)
                        && LOCKS_ITS_WORKSPACE.contains(access.getName()))
                || rowLock(access, WorkspaceSummaryQuery.class)
                // It shares the workspace before the connection.
                || (access.getTargetOwner().isAssignableTo(ConnectionLocks.class)
                        && GRANT_LOCKS.contains(access.getName()))
                || (access.getTargetOwner().isEquivalentTo(ProviderSyncLocks.class)
                        && access.getName().startsWith("lock"));
    }

    private static int firstLine(JavaCodeUnit unit, Predicate<JavaCodeUnitAccess<?>> lock) {
        return accesses(unit)
                .filter(lock)
                .mapToInt(JavaCodeUnitAccess::getLineNumber)
                .min()
                .orElse(Integer.MAX_VALUE);
    }

    /** Whether the access row-locks the repository's table, or runs a method that does. */
    private static boolean locks(JavaCodeUnitAccess<?> access, Class<?> repository) {
        return reaches(access, inner -> rowLock(inner, repository));
    }

    /** Whether the access locks a connection row, or runs a method that does. */
    private static boolean locksAConnection(JavaCodeUnitAccess<?> access) {
        return reaches(
                access,
                inner -> rowLock(inner, ConnectionRepository.class)
                        || (inner.getTargetOwner().isAssignableTo(ConnectionRepository.class)
                                && CONNECTION_LOCKS.contains(inner.getName()))
                        // A port between the caller and the grant would put the lock out of reach.
                        || (inner.getTargetOwner().isAssignableTo(ConnectionLocks.class)
                                && GRANT_LOCKS.contains(inner.getName()))
                        // It locks the connection two calls deep.
                        || (inner.getTargetOwner().isEquivalentTo(ProviderResourceRegistrations.class)
                                && inner.getName().equals("prepareCredentialCompletion")));
    }

    /** Whether the access locks a workspace row, or runs a method that does. */
    private static boolean locksAWorkspace(JavaCodeUnitAccess<?> access) {
        return reaches(access, ProviderSyncLockOrderArchitectureTest::workspaceLock);
    }

    private static boolean reaches(JavaCodeUnitAccess<?> access, Predicate<JavaCodeUnitAccess<?>> lock) {
        return lock.test(access)
                || runs(access).anyMatch(method -> accesses(method).anyMatch(lock));
    }

    private static boolean rowLock(JavaCodeUnitAccess<?> access, Class<?> repository) {
        String name = access.getName();
        return access.getTargetOwner().isAssignableTo(repository)
                && (name.startsWith("lock")
                        || name.startsWith("tryLock")
                        || name.contains("ForUpdate")
                        || name.contains("ForShare"));
    }

    /**
     * The methods that the access can run: the target, and its overrides in the target's production subclasses. Test
     * subclasses, such as stubs, are left out. The target's own class is kept, so the fixtures below can run the rules.
     */
    private static Stream<JavaMethod> runs(JavaCodeUnitAccess<?> access) {
        JavaClass owner = access.getTargetOwner();
        if (!owner.getPackageName().startsWith(BASE_PACKAGE)) return Stream.empty();
        List<String> parameters = access.getTarget().getRawParameterTypes().stream()
                .map(JavaClass::getName)
                .toList();
        return Stream.concat(
                        Stream.of(owner),
                        owner.getAllSubclasses().stream().filter(HephaestusArchitectureTest::inProduction))
                .flatMap(type -> type.getMethods().stream())
                .filter(method -> method.getName().equals(access.getName())
                        && method.getRawParameterTypes().stream()
                                .map(JavaClass::getName)
                                .toList()
                                .equals(parameters));
    }
}
