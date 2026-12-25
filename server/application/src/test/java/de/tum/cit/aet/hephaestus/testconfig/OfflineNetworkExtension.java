package de.tum.cit.aet.hephaestus.testconfig;

import java.util.List;
import org.junit.jupiter.api.extension.AfterAllCallback;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/**
 * Fails a test that tried to resolve a real host, and forgets the names that its class declared. JUnit registers it for
 * every class through {@code META-INF/services}; a fire-and-forget call whose error nobody reads still fails its test.
 * Tests run beside each other, so each attempt belongs to the {@link CurrentTest} of its thread. What no test reports
 * fails the run at its end: an attempt of a class's setup, of background work, or of a test that had ended.
 */
public final class OfflineNetworkExtension implements BeforeAllCallback, AfterEachCallback, AfterAllCallback {

    private static final ExtensionContext.Namespace NAMESPACE =
            ExtensionContext.Namespace.create(OfflineNetworkExtension.class);

    @Override
    public void beforeAll(ExtensionContext context) {
        context.getRoot().getStore(NAMESPACE).computeIfAbsent(AutoCloseable.class, _ ->
                (AutoCloseable) () -> assertNone("Work of no running test", OfflineNetwork.forgetAllAttempts()));
    }

    @Override
    public void afterEach(ExtensionContext context) {
        // CurrentTest may already have left the test, so its id comes from the context.
        assertNone(context.getDisplayName(), OfflineNetwork.forgetAttempts(context.getUniqueId()));
    }

    @Override
    public void afterAll(ExtensionContext context) {
        // A nested class shares the names its enclosing class declared.
        if (context.getParent().flatMap(ExtensionContext::getTestClass).isEmpty())
            OfflineNetwork.forgetAnswers(context.getRequiredTestClass());
    }

    private static void assertNone(String who, List<String> attempts) {
        if (!attempts.isEmpty()) {
            throw new AssertionError(who + " tried to reach real hosts "
                    + attempts.stream().distinct().toList()
                    + "; tests resolve no real hosts (docs/contributor/testing.mdx)");
        }
    }
}
