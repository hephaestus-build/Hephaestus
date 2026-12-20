package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.MethodModel;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.classfile.constantpool.MethodHandleEntry;
import java.lang.classfile.instruction.ConstantInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.LineNumber;
import java.lang.classfile.instruction.NewObjectInstruction;
import java.lang.constant.ClassDesc;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * ShedLock returns from a locked method without running it while an earlier run's floor still holds the lock, so a test
 * that calls such a method on a bean can pass without running it. Each such call follows {@link ScheduledLocks#free}
 * for that method in the same method body, one free for each call. A lambda belongs to the method that declares it.
 *
 * <p>A test that builds a job itself calls an object with no lock. The rule accepts a call in a method that builds the
 * job's class, and a call in a test class that builds it and injects no bean of it.
 */
class ScheduledLockCallArchTest extends HephaestusArchitectureTest {

    /** The tests of the lock itself: they call a locked job to see it skip a run while another context holds it. */
    private static final Set<String> LOCK_TESTS =
            Set.of("de.tum.cit.aet.hephaestus.platform.runtime.ScheduledWorkAcrossReplicasIntegrationTest");

    @Test
    void shouldFreeTheLockBeforeATestCallsAScheduledBean() {
        Set<String> locked = lockedMethods(classes);
        Map<String, List<JavaClass>> tests = classesWithTests.stream()
                .filter(type -> !inProduction(type))
                // This package holds the samples that break the rule on purpose.
                .filter(type -> !type.getPackageName().equals(getClass().getPackageName()))
                .collect(Collectors.groupingBy(type -> type.getName().split("\\$", 2)[0]));
        Map<String, List<String>> violations = new TreeMap<>();
        tests.forEach((name, group) -> {
            List<String> calls = unfreedCalls(group, locked);
            if (!calls.isEmpty()) violations.put(name, calls);
        });

        assertThat(locked).isNotEmpty();
        assertThat(violations.keySet())
                .as(
                        "Call ScheduledLocks.free for the job's method before each call, in the same method body: %s",
                        violations)
                .containsExactlyInAnyOrderElementsOf(LOCK_TESTS);
    }

    @Test
    void shouldAcceptACallThatFollowsAFreeOrUsesTheTestsOwnJob() {
        assertThat(sample(FreesFirst.class)).isEmpty();
        assertThat(sample(FreesInTheLambda.class)).isEmpty();
        assertThat(sample(BuildsTheJob.class)).isEmpty();
        assertThat(sample(BuildsAndCallsInALambda.class)).isEmpty();
        assertThat(sample(BuildsInAHelper.class)).isEmpty();
    }

    @Test
    void shouldReportACallThatTheLockCanSkip() {
        assertThat(sample(CallsTheBean.class)).hasSize(1);
        assertThat(sample(CallsTwiceAfterOneFree.class)).hasSize(1);
        assertThat(sample(FreesAnotherMethod.class)).hasSize(1);
        assertThat(sample(PassesAReference.class)).hasSize(1);
        assertThat(sample(BuildsOneAndCallsTheBean.class)).hasSize(1);
    }

    private static List<String> sample(Class<?> type) {
        return unfreedCalls(
                List.of(classesWithTests.get(type)), lockedMethods(List.of(classesWithTests.get(SampleJob.class))));
    }

    /** The {@code @SchedulerLock} methods of {@code types}, as {@code Owner#name()V}. */
    private static Set<String> lockedMethods(Iterable<JavaClass> types) {
        Set<String> locked = new HashSet<>();
        for (JavaClass type : types) {
            type.getMethods().stream()
                    .filter(method -> method.isAnnotatedWith(SchedulerLock.class))
                    .forEach(method -> locked.add(type.getName() + "#" + method.getName() + method.getDescriptor()));
        }
        return locked;
    }

    /** The calls of a locked method in one test class and its nested classes that the lock can skip. */
    private static List<String> unfreedCalls(Collection<JavaClass> group, Set<String> locked) {
        Set<String> owners = locked.stream().map(key -> key.split("#", 2)[0]).collect(Collectors.toSet());
        if (group.stream()
                .flatMap(type -> type.getCodeUnitAccessesFromSelf().stream())
                .noneMatch(access -> owners.contains(access.getTargetOwner().getName()))) {
            return List.of();
        }
        Set<String> injected = group.stream()
                .flatMap(type -> type.getFields().stream())
                .filter(field -> field.isAnnotatedWith(Autowired.class) || field.isAnnotatedWith(MockitoSpyBean.class))
                .flatMap(field -> field.getAllInvolvedRawTypes().stream())
                .map(JavaClass::getName)
                .collect(Collectors.toSet());
        List<Body> bodies =
                group.stream().flatMap(type -> bodies(type, locked).stream()).toList();
        Set<String> built = bodies.stream().flatMap(body -> body.built.stream()).collect(Collectors.toSet());

        List<String> unfreed = new ArrayList<>();
        for (Body body : bodies) {
            for (Call call : body.calls) {
                if (body.built.contains(call.owner) || (built.contains(call.owner) && !injected.contains(call.owner)))
                    continue;
                unfreed.add(body.name + ":" + call.line + " calls " + call.owner + "." + call.method);
            }
        }
        return unfreed;
    }

    /** One method of a test with the lambdas that it declares: what it builds, and the locked calls with no free. */
    private static final class Body {
        private final String name;
        private final Set<String> built = new HashSet<>();
        private final Set<String> freed = new HashSet<>();
        private final List<Call> calls = new ArrayList<>();

        private Body(String name) {
            this.name = name;
        }

        private void call(MemberRefEntry target, int line, Set<String> locked) {
            String owner = target.owner().asInternalName().replace('/', '.');
            String method = target.name().stringValue();
            if (!locked.contains(owner + "#" + method + target.type().stringValue())) return;
            // Consumed: a second call after one free meets the floor that the first call left.
            if (!freed.remove(owner + "#" + method)) calls.add(new Call(owner, method, line));
        }
    }

    private record Call(String owner, String method, int line) {}

    private static List<Body> bodies(JavaClass type, Set<String> locked) {
        ClassModel model;
        try (var bytes = type.getSource().orElseThrow().getUri().toURL().openStream()) {
            model = ClassFile.of().parse(bytes.readAllBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        Map<String, MethodModel> lambdas = new HashMap<>();
        for (MethodModel method : model.methods()) {
            if (isLambda(method.methodName().stringValue())) {
                lambdas.put(
                        method.methodName().stringValue() + method.methodType().stringValue(), method);
            }
        }
        List<Body> bodies = new ArrayList<>();
        for (MethodModel method : model.methods()) {
            String name = method.methodName().stringValue();
            if (isLambda(name)) continue;
            Body body = new Body(type.getName() + "." + name);
            read(model, method, lambdas, locked, body);
            bodies.add(body);
        }
        return bodies;
    }

    private static boolean isLambda(String method) {
        return method.startsWith("lambda$");
    }

    private static void read(
            ClassModel model, MethodModel method, Map<String, MethodModel> lambdas, Set<String> locked, Body body) {
        if (method.code().isEmpty()) return;
        int line = 0;
        String type = "";
        String text = "";
        for (var element : method.code().orElseThrow()) {
            switch (element) {
                case LineNumber number -> line = number.line();
                // ScheduledLocks.free takes the job's class and the method's name as its last two constants.
                case ConstantInstruction constant -> {
                    if (constant.constantValue() instanceof ClassDesc desc) {
                        type = desc.descriptorString().replaceAll("^L|;$", "").replace('/', '.');
                    } else if (constant.constantValue() instanceof String value) {
                        text = value;
                    }
                }
                case NewObjectInstruction creation ->
                    body.built.add(creation.className().asInternalName().replace('/', '.'));
                case InvokeInstruction invoke -> {
                    if (invoke.owner()
                            .asInternalName()
                            .equals(ScheduledLocks.class.getName().replace('.', '/'))) {
                        body.freed.add(type + "#" + text);
                    } else {
                        body.call(invoke.method(), line, locked);
                    }
                }
                case InvokeDynamicInstruction dynamic -> {
                    MethodHandleEntry handle = implementation(dynamic);
                    if (handle == null) continue;
                    MemberRefEntry target = handle.reference();
                    MethodModel lambda = target.owner().equals(model.thisClass())
                            ? lambdas.get(
                                    target.name().stringValue() + target.type().stringValue())
                            : null;
                    if (lambda == null) {
                        body.call(target, line, locked);
                    } else {
                        read(model, lambda, lambdas, locked, body);
                    }
                }
                default -> {}
            }
        }
    }

    /** The method behind a lambda or a method reference, or null for another dynamic call. */
    private static @Nullable MethodHandleEntry implementation(InvokeDynamicInstruction dynamic) {
        if (!dynamic.bootstrapMethod().owner().descriptorString().equals("Ljava/lang/invoke/LambdaMetafactory;")) {
            return null;
        }
        return dynamic.invokedynamic().bootstrap().arguments().get(1) instanceof MethodHandleEntry handle
                ? handle
                : null;
    }

    // The samples are no @Component: integration contexts scan the test tree, and would register them.

    static class SampleJob {
        @SchedulerLock(name = "sample-run", lockAtMostFor = "PT1M", lockAtLeastFor = "PT1S")
        void run() {}

        @SchedulerLock(name = "sample-other", lockAtMostFor = "PT1M", lockAtLeastFor = "PT1S")
        void other() {}
    }

    static class FreesFirst {
        void test(JdbcTemplate jdbc, SampleJob job) {
            ScheduledLocks.free(jdbc, SampleJob.class, "run");
            job.run();
        }
    }

    static class FreesInTheLambda {
        Runnable test(JdbcTemplate jdbc, SampleJob job) {
            return () -> {
                ScheduledLocks.free(jdbc, SampleJob.class, "run");
                job.run();
            };
        }
    }

    static class BuildsTheJob {
        void test() {
            new SampleJob().run();
        }
    }

    static class BuildsAndCallsInALambda {
        @Autowired
        @Nullable
        SampleJob bean;

        Runnable test() {
            SampleJob own = new SampleJob();
            return () -> own.run();
        }
    }

    static class BuildsInAHelper {
        SampleJob job() {
            return new SampleJob();
        }

        void test() {
            job().run();
        }
    }

    static class CallsTheBean {
        void test(SampleJob job) {
            job.run();
        }
    }

    static class CallsTwiceAfterOneFree {
        void test(JdbcTemplate jdbc, SampleJob job) {
            ScheduledLocks.free(jdbc, SampleJob.class, "run");
            job.run();
            job.run();
        }
    }

    static class FreesAnotherMethod {
        void test(JdbcTemplate jdbc, SampleJob job) {
            ScheduledLocks.free(jdbc, SampleJob.class, "other");
            job.run();
        }
    }

    static class PassesAReference {
        Runnable test(SampleJob job) {
            return job::run;
        }
    }

    static class BuildsOneAndCallsTheBean {
        @Autowired
        @Nullable
        SampleJob bean;

        SampleJob own() {
            return new SampleJob();
        }

        void test(SampleJob job) {
            job.run();
        }
    }
}
