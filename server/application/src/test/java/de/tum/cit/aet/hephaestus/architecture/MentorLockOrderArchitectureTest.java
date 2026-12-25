package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.mentor.runtime.AttemptCredential;
import de.tum.cit.aet.hephaestus.mentor.runtime.AttemptLease;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt.WorkClass;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttemptRepository;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorSourceRepository;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorTeamAttemptRepository;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorTeamAttempts;
import de.tum.cit.aet.hephaestus.mentor.runtime.Outcome;
import de.tum.cit.aet.hephaestus.mentor.runtime.TeamAttemptLease;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Query;

/**
 * The dispatch grant and the commit lock a mentor request before its attempt (MENTOR-RUNTIME-CONTRACT.md § Attempt
 * proofs). A statement that row-locks both leaves their order to the query plan, so none may. A method that locks
 * both takes the request first. A connection transition locks the connection before it erases or writes.
 */
class MentorLockOrderArchitectureTest extends HephaestusArchitectureTest {
    private static final String REQUEST = "mentor_request";
    private static final String ATTEMPT = "mentor_attempt";
    private static final List<Class<?>> REPOSITORIES =
            List.of(MentorSourceRepository.class, MentorAttemptRepository.class, MentorTeamAttemptRepository.class);
    private static final Pattern ROW_LOCK = Pattern.compile(
            "\\bFOR\\s+(?:NO\\s+KEY\\s+UPDATE|KEY\\s+SHARE|UPDATE|SHARE)\\b(?:\\s+OF\\s+(\\w+))?",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern WRITE =
            Pattern.compile("\\b(?:UPDATE|DELETE\\s+FROM)\\s+(mentor_\\w+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ATTEMPT_INSERT =
            Pattern.compile("\\bINSERT\\s+INTO\\s+mentor_attempt\\s*\\(", Pattern.CASE_INSENSITIVE);
    // The inserted values come from a SELECT that reads the request's deadline, alone or inside LEAST(...).
    private static final Pattern ATTEMPT_DEADLINE =
            Pattern.compile("\\bdeadline\\b.*\\bSELECT\\b.*\\br\\.deadline\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern TABLE = Pattern.compile(
            "\\b(FROM|JOIN)\\s+(mentor_\\w+)(?:\\s+(?:AS\\s+)?(?!(?:WHERE|ON|JOIN|FOR|ORDER|LIMIT|GROUP)\\b)(\\w+))?",
            Pattern.CASE_INSENSITIVE);

    /**
     * Follow-up 7: every statement that inserts an attempt takes its work deadline from its request, never later, so a
     * held lease never sees an expired request, which the commit relies on. A CHECK on {@code mentor_attempt} can
     * replace this guard with the next migration that touches the table.
     */
    @Test
    void shouldTakeEveryAttemptsDeadlineFromItsRequest() {
        var inserts = classes.stream()
                .flatMap(type -> type.getMethods().stream())
                .flatMap(method -> SourceSql.annotationSql(method, true).stream())
                .filter(sql -> ATTEMPT_INSERT.matcher(sql).find())
                .toList();
        assertThat(inserts)
                .as("the statements that insert an attempt")
                .hasSizeGreaterThanOrEqualTo(2)
                .allSatisfy(sql -> assertThat(ATTEMPT_DEADLINE.matcher(sql).find())
                        .as("its deadline is the request's, or earlier: %s", sql)
                        .isTrue());
    }

    @Test
    void shouldLockNoMentorRequestAndAttemptInOneStatement() {
        for (Class<?> repository : REPOSITORIES) {
            for (var method : repository.getDeclaredMethods()) {
                Query query = method.getAnnotation(Query.class);
                if (query == null) continue;
                assertThat(locked(query.value()).containsAll(Set.of(REQUEST, ATTEMPT)))
                        .as(
                                "%s.%s row-locks the request and the attempt together",
                                repository.getSimpleName(), method.getName())
                        .isFalse();
            }
        }
    }

    @Test
    void shouldLockTheRequestBeforeTheAttemptInEveryMethodThatLocksBoth() {
        var both = new ArrayList<String>();
        classes.stream().flatMap(type -> type.getMethods().stream()).forEach(method -> {
            OptionalInt request = firstLock(method, REQUEST);
            OptionalInt attempt = firstLock(method, ATTEMPT);
            if (request.isEmpty() || attempt.isEmpty()) return;
            both.add(method.getFullName());
            assertThat(request.getAsInt())
                    .as("%s locks the attempt before the request", method.getFullName())
                    .isLessThan(attempt.getAsInt());
        });
        // The rule is not vacuous: the claim, the renew, the control pass, prepare, the commit and the dispatch fence
        // lock both, and so do the team's claim, renew, control pass, prepare, commit and read hold.
        var attempts = classes.get(MentorAttempts.class);
        var teamAttempts = classes.get(MentorTeamAttempts.class);
        assertThat(both)
                .contains(
                        // Both claims share this body.
                        attempts.getMethod(
                                        "claimOf",
                                        long.class,
                                        MentorRequest.Kind.class,
                                        WorkClass.class,
                                        int.class,
                                        Duration.class)
                                .getFullName(),
                        attempts.getMethod("renew", AttemptLease.class, Duration.class)
                                .getFullName(),
                        attempts.getMethod("control", long.class, MentorRequest.Kind.class, int.class)
                                .getFullName(),
                        attempts.getMethod("prepare", AttemptLease.class).getFullName(),
                        // Both commits, the one that ends the attempt and the one that keeps a review's work, share
                        // this body.
                        attempts.getMethod("write", AttemptLease.class, Outcome.class, boolean.class)
                                .getFullName(),
                        // The dispatch fence's locks, which current and currentReview share.
                        attempts.getMethod("dispatchable", AttemptCredential.class)
                                .getFullName(),
                        teamAttempts
                                .getMethod("claim", ReviewScope.Team.class, WorkClass.class, int.class, Duration.class)
                                .getFullName(),
                        teamAttempts
                                .getMethod("renew", TeamAttemptLease.class, Duration.class)
                                .getFullName(),
                        teamAttempts
                                .getMethod("control", ReviewScope.Team.class, MentorRequest.Kind.class, int.class)
                                .getFullName(),
                        teamAttempts
                                .getMethod("prepare", TeamAttemptLease.class)
                                .getFullName(),
                        teamAttempts
                                .getMethod("commit", TeamAttemptLease.class, Outcome.class)
                                .getFullName(),
                        // The read hold's locks, which holdForRead and currentReview share.
                        teamAttempts
                                .getMethod("hold", TeamAttemptLease.class, Collection.class)
                                .getFullName());
    }

    /**
     * Every change of a connection's state locks the connection before a disconnect's erasure and before its own write
     * (#5545). The dispatch fence share-locks the connection before the provider store and the mentor rows, so an ending
     * that erased first could deadlock with it.
     */
    @Test
    void shouldLockTheConnectionBeforeAnEndingErasesOrWrites() {
        var lifecycle = classes.get(ConnectionLifecycle.class);
        JavaMethod lock = methodNamed(lifecycle, "lockCurrent");
        assertThat(firstCall(lock, ConnectionRepository.class, "acquireLifecycleLock"))
                .as("the lock comes before the caller's own check of the row")
                .isLessThan(firstCall(lock, Consumer.class, "accept"));

        for (String erases : List.of("eraseSooner", "finish")) {
            requireLockedCaller(lifecycle, erases, "end");
        }
        assertThat(methodNamed(lifecycle, "end").getMethodCallsFromSelf())
                .as("only finish, below the lock, runs the erasure that a caller passes")
                .noneMatch(call -> call.getTargetOwner().isEquivalentTo(Consumer.class));
        requireLockedCaller(lifecycle, "start", "activate");
    }

    /** {@code writer} saves the connection, and its only caller locks the connection first. */
    private static void requireLockedCaller(JavaClass lifecycle, String writer, String caller) {
        JavaMethod writing = methodNamed(lifecycle, writer);
        assertThat(firstCall(writing, ConnectionRepository.class, "save")).isPositive();
        assertThat(writing.getCallsOfSelf())
                .extracting(call -> call.getOrigin().getName())
                .containsOnly(caller);
        JavaMethod locking = methodNamed(lifecycle, caller);
        assertThat(firstCall(locking, ConnectionLifecycle.class, "lockCurrent"))
                .as("%s locks the connection before %s erases or writes", caller, writer)
                .isLessThan(firstCall(locking, ConnectionLifecycle.class, writer));
    }

    private static JavaMethod methodNamed(JavaClass owner, String name) {
        return owner.getMethods().stream()
                .filter(method -> method.getName().equals(name))
                .findFirst()
                .orElseThrow();
    }

    @Test
    void shouldReadTheLockedTablesOfAStatement() {
        assertThat(locked("SELECT 1 FROM mentor_attempt a JOIN mentor_request r ON r.id = a.request_id FOR UPDATE"))
                .containsExactlyInAnyOrder(ATTEMPT, REQUEST);
        assertThat(locked("SELECT s.id, (SELECT r.id FROM mentor_request r) FROM mentor_source s FOR UPDATE OF s"))
                .containsExactly("mentor_source");
        assertThat(locked("SELECT a.id FROM mentor_attempt a JOIN mentor_request r ON r.id = a.request_id"))
                .isEmpty();
        assertThat(locked("WITH d AS (SELECT id FROM mentor_attempt FOR UPDATE SKIP LOCKED) UPDATE mentor_attempt t"))
                .containsExactly(ATTEMPT);
        assertThat(locked("INSERT INTO mentor_attempt(id) SELECT r.id FROM mentor_request r"))
                .isEmpty();
    }

    /** The line of the method's first call of {@code name} on {@code owner}. */
    private static int firstCall(JavaMethod method, Class<?> owner, String name) {
        OptionalInt line = method.getMethodCallsFromSelf().stream()
                .filter(call -> call.getTargetOwner().isEquivalentTo(owner)
                        && call.getName().equals(name))
                .mapToInt(JavaMethodCall::getLineNumber)
                .min();
        assertThat(line)
                .as("%s calls %s.%s", method.getFullName(), owner.getSimpleName(), name)
                .isPresent();
        return line.getAsInt();
    }

    /** The line of the method's first call that row-locks the table, if any. */
    private static OptionalInt firstLock(JavaMethod method, String table) {
        return method.getMethodCallsFromSelf().stream()
                .filter(call -> REPOSITORIES.stream()
                        .anyMatch(type -> call.getTargetOwner().isEquivalentTo(type)))
                .filter(call ->
                        sql(call).map(sql -> locked(sql).contains(table)).orElse(false))
                .mapToInt(JavaMethodCall::getLineNumber)
                .min();
    }

    private static Optional<String> sql(JavaMethodCall call) {
        return call.getTarget()
                .resolveMember()
                .flatMap(member -> member.tryGetAnnotationOfType(Query.class))
                .map(Query::value);
    }

    /**
     * The mentor tables that one statement row-locks: the targets of its {@code UPDATE} and {@code DELETE}, and for each
     * locking clause the tables it names, or else the tables of the {@code FROM} that precedes it. An insert locks no
     * existing row of its own.
     */
    static Set<String> locked(String sql) {
        var tables = new TreeSet<String>();
        Matcher write = WRITE.matcher(sql);
        while (write.find()) tables.add(write.group(1).toLowerCase(Locale.ROOT));
        Matcher lock = ROW_LOCK.matcher(sql);
        while (lock.find()) {
            var named = new ArrayList<String[]>();
            Matcher table = TABLE.matcher(sql.substring(0, lock.start()));
            while (table.find()) {
                if (table.group(1).equalsIgnoreCase("FROM")) named.clear();
                named.add(new String[] {table.group(2).toLowerCase(Locale.ROOT), table.group(3)});
            }
            String of = lock.group(1);
            Matcher every = TABLE.matcher(sql);
            if (of != null) {
                while (every.find()) {
                    if (of.equalsIgnoreCase(every.group(3)) || of.equalsIgnoreCase(every.group(2))) {
                        tables.add(every.group(2).toLowerCase(Locale.ROOT));
                    }
                }
            } else {
                named.forEach(entry -> tables.add(entry[0]));
            }
        }
        return tables;
    }
}
