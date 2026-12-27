package de.tum.cit.aet.hephaestus.testconfig;

import java.util.List;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.context.ApplicationListener;

/**
 * Links the two classes with which Spring MVC answers a finished asynchronous request, before a test context serves
 * its first one.
 *
 * <p>The JVM links a class at its first use, under a lock that pins the virtual threads that wait for it. When several
 * asynchronous requests finish together, their threads can first use these classes at once, and on a busy runner the
 * wait can outlast the limit of {@link PinnedParks#shortVmLockWait}. The JDK causes the wait, once per JVM.
 */
public class AsyncResultClasses implements ApplicationListener<ApplicationEnvironmentPreparedEvent> {

    /** The classes that {@code ServletInvocableHandlerMethod.wrapConcurrentResult} creates. */
    static final List<String> NAMES = List.of(
            "org.springframework.web.servlet.mvc.method.annotation.ServletInvocableHandlerMethod$ConcurrentResultHandlerMethod",
            "org.springframework.web.servlet.mvc.method.annotation.ServletInvocableHandlerMethod$ConcurrentResultMethodParameter");

    @Override
    public void onApplicationEvent(ApplicationEnvironmentPreparedEvent event) {
        try {
            for (String name : NAMES) {
                // Initializes the class, which links it first.
                Class.forName(name);
            }
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException("Spring renamed a class of its asynchronous results", e);
        }
    }
}
