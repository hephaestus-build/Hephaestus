package de.tum.cit.aet.hephaestus.testconfig;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.platform.commons.support.AnnotationSupport;

/**
 * The test that a thread works for. Tests run beside each other in one application, so what a check finds in it must
 * name the test that caused it. JUnit registers this for every class through {@code META-INF/services}.
 *
 * <p>A thread that a test starts belongs to that test. A thread of the server belongs to the test whose request it
 * serves, which {@link TestRequests} tells it, and so does a thread that starts while it serves that request.
 */
public final class CurrentTest implements BeforeAllCallback, BeforeEachCallback, AfterEachCallback, AfterAllCallback {

    static {
        // Awaitility asks ten times each second by default, so a test would wait up to 100 ms for what is already true.
        Awaitility.setDefaultPollInterval(Duration.ofMillis(10));
    }

    /** The setup of a class, whose findings the end of the run reports. */
    private static final String SETUP = "";

    /** A request of a client that does not name its test: the next test that looks reports what it caused. */
    private static final String UNNAMED = "unnamed";

    private static final InheritableThreadLocal<@Nullable Running> RUNNING = new InheritableThreadLocal<>();

    /** The test that has the application for itself: every thread works for it, also one that an earlier test started. */
    private static volatile @Nullable Running alone;

    private static final InheritableThreadLocal<@Nullable String> SERVED = new InheritableThreadLocal<>();
    private static final Map<String, Running> ACTIVE = new ConcurrentHashMap<>();
    private static final AtomicBoolean ENDED = new AtomicBoolean();

    /** The running test that made each workspace. */
    private static final Map<Long, String> OWNERS = new ConcurrentHashMap<>();

    /** What stands for a bean, by the class of the bean and then by the running test. */
    private static final Map<Class<?>, Map<String, Object>> DOUBLES = new ConcurrentHashMap<>();

    /**
     * @param testClass the outermost class of the test
     * @param people the account that stands for each role of the mock tokens, such as {@code mentor}
     */
    private record Running(String id, Class<?> testClass, Map<String, Long> people) {
        Running(String id, ExtensionContext context) {
            this(id, IsolatedTests.topLevel(context.getRequiredTestClass()), new ConcurrentHashMap<>());
        }
    }

    @Override
    public void beforeAll(ExtensionContext context) {
        context.getRoot()
                .getStore(ExtensionContext.Namespace.create(CurrentTest.class))
                .computeIfAbsent(AutoCloseable.class, _ -> (AutoCloseable) CurrentTest::reportTheRest);
        RUNNING.set(new Running(SETUP, context));
    }

    @Override
    public void beforeEach(ExtensionContext context) {
        var running = new Running(context.getUniqueId(), context);
        ACTIVE.put(running.id(), running);
        RUNNING.set(running);
        if (IsolatedTests.contains(running.testClass())) alone = running;
        context.getRequiredTestInstances().getAllInstances().forEach(OwnDoubles::prepare);
    }

    @Override
    public void afterEach(ExtensionContext context) {
        alone = null;
        ACTIVE.remove(context.getUniqueId());
        DOUBLES.values().forEach(own -> own.remove(context.getUniqueId()));
        OWNERS.values().removeIf(context.getUniqueId()::equals);
        beforeAll(context);
    }

    @Override
    public void afterAll(ExtensionContext context) {
        if (context.getParent().flatMap(ExtensionContext::getTestClass).isEmpty()) RUNNING.remove();
    }

    /** Fails the run with what no test reported: the setup of a class, or a request that ended after the last test. */
    private static void reportTheRest() {
        ENDED.set(true);
        AuditedRequestCheck.assertNoViolations();
        HttpInTransactionCheck.assertNoViolations();
    }

    private static @Nullable Running running() {
        Running only = alone;
        return only == null ? RUNNING.get() : only;
    }

    /** The test that this thread works for. */
    public static String id() {
        String served = SERVED.get();
        if (served != null && alone == null) return served;
        Running running = running();
        return running == null ? SETUP : running.id();
    }

    /** Whether the running test is the one to report what {@code id} caused: its own, or that of a test that ended. */
    static boolean reports(String id) {
        return ENDED.get() || id.equals(id()) || (!id.equals(SETUP) && !runs(id));
    }

    static boolean runs(String id) {
        return ACTIVE.containsKey(id);
    }

    /**
     * Whether the running test caused {@code id}, or a client that does not name its test did. What a test that ended
     * caused is not for this one to accept.
     */
    static boolean accepts(String id) {
        return id.equals(id()) || id.equals(UNNAMED);
    }

    /** Whether the running test has the application and its database for itself. */
    public static boolean isIsolated() {
        Running running = running();
        return running != null && IsolatedTests.contains(running.testClass());
    }

    /** Fails a test that stops or changes the whole application while other tests run beside it. */
    static void requireAlone(String what) {
        if (!isIsolated() && !AnnotationSupport.isAnnotated(testClass(), Isolated.class))
            throw new IllegalStateException(what + " reaches every test: annotate "
                    + testClass().getSimpleName() + " with @Isolated (docs/contributor/testing.mdx)");
    }

    /** The outermost class of the test that this thread works for. */
    static Class<?> testClass() {
        Running running = running();
        if (running == null) throw new IllegalStateException("Only a test has a class");
        return running.testClass();
    }

    /** From now on, a request of this test with the mock token of {@code role} is one of this account. */
    public static void signInAs(String role, long accountId) {
        Running running = running();
        if (running == null) throw new IllegalStateException("Only a test has people");
        running.people().put(role, accountId);
    }

    static @Nullable Long account(String role) {
        Running running = running();
        return running == null ? null : running.people().get(role);
    }

    /**
     * From now on, a call that names this workspace belongs to this test, whichever thread makes it. A workspace that
     * the setup of a class makes belongs to no test: each test of the class uses it.
     */
    public static void owns(long workspaceId) {
        if (!id().equals(SETUP)) OWNERS.put(workspaceId, id());
    }

    static void use(Class<?> bean, Object own) {
        Running running = running();
        if (running == null || running.id().equals(SETUP)) throw new IllegalStateException("Only a test has doubles");
        DOUBLES.computeIfAbsent(bean, _ -> new ConcurrentHashMap<>()).put(running.id(), own);
    }

    /** The double for {@code bean} of the test that owns the workspace, else of the running test. */
    static @Nullable Object ownDouble(Class<?> bean, Supplier<@Nullable Long> workspaceId) {
        var own = DOUBLES.get(bean);
        if (own == null || own.isEmpty()) return null;
        Long workspace = workspaceId.get();
        String owner = workspace == null ? null : OWNERS.get(workspace);
        return own.get(owner == null ? id() : owner);
    }

    /** Marks this server thread as working for the test, until the returned handle is closed. */
    static Served serve(@Nullable String id) {
        SERVED.set(id == null ? UNNAMED : id);
        return SERVED::remove;
    }

    @FunctionalInterface
    interface Served extends AutoCloseable {
        @Override
        void close();
    }
}
