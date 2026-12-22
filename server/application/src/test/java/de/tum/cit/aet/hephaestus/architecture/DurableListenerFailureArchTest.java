package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.InstanceofCheck;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.domain.TryCatchBlock;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.TransientFailures;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.asm.ClassReader;
import org.springframework.asm.ClassVisitor;
import org.springframework.asm.Handle;
import org.springframework.asm.Label;
import org.springframework.asm.MethodVisitor;
import org.springframework.asm.Opcodes;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.modulith.events.ApplicationModuleListener;

/**
 * A durable listener settles each domain failure that it can meet: it records the failure's stop reason and completes
 * its publication. A domain failure that escapes it repeats on every resubmission, so the publication uses all its
 * attempts and ends exhausted ({@code NotificationRedeliveryJob#MAX_ATTEMPTS}) instead of a recorded stop.
 *
 * <p>For each {@code @ApplicationModuleListener}, the test collects the project's runtime exceptions that the code it
 * calls can construct, and leaves out those that a {@code catch} in the listener's own class encloses, and the
 * transient ones that {@link TransientFailures} names. Each remaining exception must be in {@link #ESCAPES}, so a new
 * escape fails here, and a listener that no longer lets one escape must leave the inventory. The walk can find fewer of
 * the deepest calls in one build than in another, so an exception that a run does not find is no failure.
 *
 * <p>Limits: the walk follows direct calls, and an interface call to each production implementation, up to {@link
 * #DEPTH} calls deep. A {@code catch} that throws its exception again passes the failure on, so it settles nothing;
 * the bytecode of the listener's class shows it. It proves no behaviour: #5196 tracks a test per listener
 * below that a permanent failure records its stop reason.
 */
class DurableListenerFailureArchTest extends HephaestusArchitectureTest {

    private static final int DEPTH = 8;

    /**
     * Listener ({@code Type.method(Parameter)}) to the domain exceptions that escape it today, and why. Each name is
     * qualified below {@code BASE_PACKAGE}, so two types with one simple name cannot share an entry. It may only
     * shrink: settle a failure in its listener and remove it here.
     */
    private static final Map<String, Escape> ESCAPES = Map.ofEntries(
            Map.entry(
                    "work.scm.gitlab.workspace.GitLabConnectionStateListener.onDeactivated(connections.events.ConnectionLifecycleEvent$Deactivated)",
                    new Escape(
                            Set.of(
                                    "connections.spi.CredentialUnreadableException",
                                    "platform.security.EncryptionException"),
                            "#5196: kept on purpose. The walk sees only catches in this class. The token read is"
                                    + " ProviderResourceRepairs.retainedCredential, which catches"
                                    + " CredentialUnreadableException and MissingCredentialKeyException and goes on"
                                    + " without a token. CredentialReader turns each other EncryptionException into"
                                    + " CredentialUnreadableException, so none reaches the listener. The repair then"
                                    + " stops as NEEDS_AUTHORIZATION")),
            Map.entry(
                    "reviews.review.ItemEventReviewListener.on(work.api.ItemEventRecorded)",
                    new Escape(
                            Set.of(
                                    "platform.errors.EntityNotFoundException",
                                    "work.scm.domain.workdir.GitRepositoryManager$GitOperationException",
                                    "platform.errors.InvalidInputException",
                                    "work.spi.ItemCaptureException",
                                    "work.scm.domain.workdir.GitRepositoryManager$RepositoryFetchException",
                                    "reviews.review.ReviewRequestRefused"),
                            "#5196: kept on purpose. The listener settles the item's absence, an unavailable version,"
                                    + " missing occasion evidence, a record that Hephaestus cannot read"
                                    + " (UNREADABLE_FILE_KIND, STORED_RECORD_INVALID), evidence that is too large"
                                    + " (SOURCE_TOO_LARGE), work"
                                    + " that may not be read yet (CONSENT_WITHHELD waits on the newest occasion) and"
                                    + " each refusal that has a reason. The rest repeats only while its cause lasts,"
                                    + " or it names no truthful reason. A capture fault (SOURCE_NOT_READY,"
                                    + " CAPTURE_FAILED, CHECKOUT_UNVERIFIED: a failed fetch can clear), a Git fetch"
                                    + " failure, a busy mirror and a full disk retry while the occasion stays open"
                                    + " (#5190). A missing non-item dependency"
                                    + " and a broken invariant (no unambiguous source, an unsupported item kind) have"
                                    + " no occasion reason. ReviewRequestRefused is thrown only for a member's"
                                    + " request, never for an event's, but the walk cannot tell")),
            Map.entry(
                    "reviews.review.ItemEventReviewListener.on(work.api.ItemSourceObserved)",
                    new Escape(
                            Set.of(
                                    "work.spi.ItemCaptureException",
                                    "work.scm.domain.workdir.GitRepositoryManager$RepositoryFetchException"),
                            "#5196: kept on purpose. The freshness read already turns a capture failure into an"
                                    + " unverifiable source, but the walk sees only catches in this class. A Git fetch"
                                    + " failure is an outage or a busy mirror that the next attempt survives, and no"
                                    + " occasion is involved")),
            Map.entry(
                    "connections.connection.repair.ProviderResourceRepairDispatcher.on(connections.events.ConnectionCredentialsReplacedEvent)",
                    new Escape(
                            Set.of(
                                    "connections.spi.CredentialUnreadableException",
                                    "platform.security.EncryptionException",
                                    "platform.errors.InvalidInputException"),
                            "#5196: kept on purpose. The walk sees only catches in this class. The credential read is"
                                    + " ProviderResourceRepairs.retainedCredential, which settles an unreadable"
                                    + " credential as a repair without a token, and the adapter stops it as"
                                    + " NEEDS_AUTHORIZATION. InvalidInputException comes only from the GitLabConfig"
                                    + " constructor, when withoutWebhooks copies a configuration that"
                                    + " already passed it.")),
            Map.entry(
                    "connections.connection.repair.ProviderResourceRepairDispatcher.on(connections.connection.repair.ProviderResourceRepairRequested)",
                    new Escape(
                            Set.of(
                                    "connections.spi.CredentialUnreadableException",
                                    "platform.security.EncryptionException",
                                    "platform.errors.InvalidInputException"),
                            "#5196: kept on purpose. The walk sees only catches in this class. The credential read is"
                                    + " ProviderResourceRepairs.retainedCredential, which settles an unreadable"
                                    + " credential as a repair without a token, and the adapter stops it as"
                                    + " NEEDS_AUTHORIZATION. InvalidInputException comes only from the GitLabConfig"
                                    + " constructor, when withoutWebhooks copies a configuration that"
                                    + " already passed it.")),
            Map.entry(
                    "connections.connection.ProviderTeardown.on(connections.connection.ProviderTeardownRequested)",
                    new Escape(
                            Set.of(
                                    "connections.spi.CredentialUnreadableException",
                                    "platform.security.EncryptionException",
                                    "work.scm.domain.common.exception.InstallationNotFoundException",
                                    "platform.errors.InvalidInputException",
                                    "connections.outline.client.OutlineApiException",
                                    "connections.outline.client.OutlineRateLimitedException",
                                    "mentor.slack.connect.SlackOAuthException"),
                            "#5196: kept on purpose. The walk sees only catches in this class."
                                    + " ProviderResourceRepairDispatcher.dispatch records each failed removal as one that"
                                    + " awaits confirmation, and leaves a failed discovery open for the next check."
                                    + " ProviderResourceRepairs.retainedCredential settles an unreadable credential as a"
                                    + " repair without a token. InvalidInputException comes only from the GitLabConfig"
                                    + " constructor, for a configuration that already passed it")),
            Map.entry(
                    "reviews.review.ReviewCommandListener.on(reviews.events.BotCommandReceivedEvent)",
                    new Escape(
                            Set.of(
                                    "connections.spi.CredentialUnreadableException",
                                    "connections.spi.FeedbackDeliveryException",
                                    "work.scm.domain.workdir.GitRepositoryManager$GitOperationException",
                                    "work.scm.domain.common.exception.InstallationNotFoundException",
                                    "work.scm.domain.common.exception.InstallationSuspendedException",
                                    "connections.egress.OutboundEgressSuppressedException",
                                    "work.scm.domain.workdir.GitRepositoryManager$RepositoryFetchException",
                                    "reviews.review.ReviewRequestRefused"),
                            "#5196: kept on purpose. The walk sees only catches in this class. Each"
                                    + " ScmCommentReplySink catches its own failures, so a reply is sent once or is"
                                    + " logged. ReviewRequestService turns ReviewRequestRefused into an answer."
                                    + " RepositoryFetchException comes from the repository and file items that the walk"
                                    + " follows, and a comment never asks for those. Not settled yet:"
                                    + " GitOperationException, when the server cannot read its local mirror")),
            Map.entry(
                    "mentor.slack.events.SlackPersonErasureService.onOptOutResultErasure(mentor.slack.events.SlackPersonErasureService$OptOutResultErasure)",
                    new Escape(
                            Set.of("accounts.privacy.spi.PersonDataCopyUnresolved"),
                            "#5196: kept on purpose. A copy of feedback on the person's results has a provider"
                                    + " write or an answer that nothing settled yet. The erasure must not delete the"
                                    + " feedback past it, and a later attempt finds the copy settled")),
            Map.entry(
                    "mentor.slack.interactivity.SlackInteractivityHandler.onOptOutConfirmation(mentor.slack.interactivity.SlackInteractivityHandler$OptOutConfirmation)",
                    new Escape(
                            Set.of(
                                    "mentor.conversation.turn.exception.ConversationRefusedException",
                                    "platform.errors.EntityNotFoundException",
                                    "platform.errors.JournalPendingException",
                                    "connections.egress.OutboundEgressSuppressedException",
                                    "connections.spi.FeedbackDeliveryException"),
                            "#5196: kept on purpose. JournalPendingException says that the copy of the"
                                    + " withdrawal is not stored yet, and the person gets the confirmation only after"
                                    + " it is. The walk sees only catches in this class: ConversationAdmission.refusal"
                                    + " settles a refused person. SlackMessageService turns a suppressed send into"
                                    + " SlackSendException, which this listener catches. The walk also counts the"
                                    + " FeedbackDeliveryException constructor that OutboundEgressSuppressedException"
                                    + " calls. An account deleted between two reads is absent in the next attempt")));

    private record Escape(Set<String> exceptions, String reason) {}

    @Test
    void shouldLetNoDomainFailureEscapeADurableListenerBeyondTheInventory() {
        Set<JavaClass> transientTypes = transientTypes();
        Map<String, Set<String>> found = new TreeMap<>();
        for (JavaMethod listener : durableListeners()) {
            var walk = new Walk(listener.getOwner(), transientTypes);
            Set<String> escaping = walk.escapes(listener, Set.of(), 0).stream()
                    .map(DurableListenerFailureArchTest::name)
                    .collect(Collectors.toCollection(TreeSet::new));
            if (!escaping.isEmpty()) found.put(id(listener), escaping);
        }

        ESCAPES.forEach(
                (listener, escape) -> assertThat(escape.reason()).as(listener).isNotBlank());
        Map<String, Set<String>> unlisted = new TreeMap<>();
        found.forEach((listener, escaping) -> {
            var listed = ESCAPES.containsKey(listener) ? ESCAPES.get(listener).exceptions() : Set.<String>of();
            var extra = escaping.stream()
                    .filter(type -> !listed.contains(type))
                    .collect(Collectors.toCollection(TreeSet::new));
            if (!extra.isEmpty()) unlisted.put(listener, extra);
        });
        assertThat(unlisted).as("""
                        These domain failures escape durable listeners, and ESCAPES does not list them. Settle each one \
                        in its listener: record its stop reason and complete the publication. List one only for a \
                        failure that is transient by design, and say why.""").isEmpty();
        assertThat(ESCAPES.keySet().stream()
                        .filter(listener -> !found.containsKey(listener))
                        .toList())
                .as("These listeners let no domain failure escape any more: remove them from ESCAPES")
                .isEmpty();
    }

    private static List<JavaMethod> durableListeners() {
        return classes.stream()
                .flatMap(owner -> owner.getMethods().stream())
                .filter(method ->
                        AnnotatedElementUtils.hasAnnotation(method.reflect(), ApplicationModuleListener.class))
                .toList();
    }

    /** The project's types that {@link TransientFailures} counts as transient: a retry is right for them. */
    private static Set<JavaClass> transientTypes() {
        return classes.get(TransientFailures.class).getCodeUnits().stream()
                .flatMap(unit -> unit.getInstanceofChecks().stream())
                .map(InstanceofCheck::getRawType)
                .filter(type -> type.getPackageName().startsWith(BASE_PACKAGE))
                .collect(Collectors.toSet());
    }

    /** {@code Type.method(Parameter)}: overloads of one listener method are separate listeners. */
    private static String id(JavaMethod method) {
        return name(method.getOwner()) + "." + method.getName()
                + method.getRawParameterTypes().stream()
                        .map(DurableListenerFailureArchTest::name)
                        .collect(Collectors.joining(",", "(", ")"));
    }

    /** The binary name, below {@code BASE_PACKAGE} for a project type. */
    private static String name(JavaClass type) {
        String prefix = BASE_PACKAGE + ".";
        return type.getName().startsWith(prefix) ? type.getName().substring(prefix.length()) : type.getName();
    }

    @Test
    void shouldCountACatchThatRethrowsAsNoSettlement() {
        var fixture =
                new ClassFileImporter().importClasses(PassThroughListener.class).get(PassThroughListener.class);
        var walk = new Walk(fixture, transientTypes());

        assertThat(walk.escapes(fixture.getMethod("rethrows", Object.class), Set.of(), 0))
                .extracting(JavaClass::getSimpleName)
                .as("a handler that throws again passes the failure on")
                .containsExactly("EntityNotFoundException");
        assertThat(walk.escapes(fixture.getMethod("settles", Object.class), Set.of(), 0))
                .as("a handler that records the failure and returns settles it")
                .isEmpty();
    }

    /** A listener-shaped fixture: one catch passes its failure on, the other settles it. */
    @SuppressWarnings({"unused", "UnusedMethod", "UnusedVariable"}) // Read as bytecode only.
    private static final class PassThroughListener {
        private @Nullable String stop;

        void rethrows(Object event) {
            try {
                throw new EntityNotFoundException("event");
            } catch (EntityNotFoundException failure) {
                stop = "seen";
                throw failure;
            }
        }

        void settles(Object event) {
            try {
                throw new EntityNotFoundException("event");
            } catch (EntityNotFoundException failure) {
                stop = "recorded";
            }
            if (stop == null) throw new IllegalStateException("unreachable in the fixture");
        }
    }

    /** One listener's walk: catches count only inside the listener's own class, the boundary that settles. */
    private static final class Walk {
        private final JavaClass boundary;
        private final Set<JavaClass> transientTypes;
        private final Map<String, Set<JavaClass>> raised = new HashMap<>();
        private final Map<String, Set<String>> rethrown;

        Walk(JavaClass boundary, Set<JavaClass> transientTypes) {
            this.boundary = boundary;
            this.transientTypes = transientTypes;
            this.rethrown = rethrowingCatches(boundary);
        }

        /** What escapes {@code unit} of the listener's class, given the types that enclosing catches settle. */
        Set<JavaClass> escapes(JavaCodeUnit unit, Set<JavaClass> settled, int depth) {
            Set<JavaClass> escaping = new HashSet<>();
            for (JavaAccess<?> access : unit.getAccessesFromSelf()) {
                if (!(access instanceof JavaCall<?> call)) continue;
                Set<JavaClass> caught = new HashSet<>(settled);
                Set<String> passedOn = rethrown.getOrDefault(unit.getName() + unit.getDescriptor(), Set.of());
                caughtAround(unit, access).stream()
                        .filter(type -> !passedOn.contains(type.getName()))
                        .forEach(caught::add);
                JavaClass constructed = call.getTargetOwner();
                if (call.getName().equals("<init>") && isDomainFailure(constructed) && !settledBy(constructed, caught))
                    escaping.add(constructed);
                for (JavaCodeUnit target : targets(call)) {
                    Set<JavaClass> below = target.getOwner().equals(boundary) && depth < DEPTH
                            ? escapes(target, caught, depth + 1)
                            : raisedBy(target, depth + 1);
                    below.stream().filter(type -> !settledBy(type, caught)).forEach(escaping::add);
                }
            }
            return escaping;
        }

        /** The domain exceptions that {@code unit} and the code it calls can construct, whatever catches them. */
        private Set<JavaClass> raisedBy(JavaCodeUnit unit, int depth) {
            // Breadth first, by levels: each unit is read at its shortest distance, so the result does not depend on
            // the
            // order in which a set yields the calls, as a depth-first walk with a cycle guard would.
            String key = unit.getFullName() + "@" + depth;
            Set<JavaClass> known = raised.get(key);
            if (known != null) return known;
            Set<JavaClass> found = new HashSet<>();
            Set<JavaCodeUnit> seen = new HashSet<>(Set.of(unit));
            Set<JavaCodeUnit> level = Set.of(unit);
            for (int at = depth; at <= DEPTH && !level.isEmpty(); at++) {
                Set<JavaCodeUnit> next = new HashSet<>();
                for (JavaCodeUnit current : level) {
                    for (JavaAccess<?> access : current.getAccessesFromSelf()) {
                        if (!(access instanceof JavaCall<?> call)) continue;
                        JavaClass owner = call.getTargetOwner();
                        if (call.getName().equals("<init>") && isDomainFailure(owner)) found.add(owner);
                        for (JavaCodeUnit target : targets(call)) if (seen.add(target)) next.add(target);
                    }
                }
                level = next;
            }
            raised.put(key, found);
            return found;
        }

        private boolean isDomainFailure(JavaClass type) {
            return type.isAssignableTo(RuntimeException.class)
                    && type.getPackageName().startsWith(BASE_PACKAGE)
                    && inProduction(type)
                    && transientTypes.stream().noneMatch(other -> type.isAssignableTo(other.getName()));
        }

        /** Per method ({@code name + descriptor}), the caught types that one of its handlers throws again. */
        private static Map<String, Set<String>> rethrowingCatches(JavaClass owner) {
            Map<String, Set<String>> found = new HashMap<>();
            String resource = owner.getName().replace('.', '/') + ".class";
            try (InputStream in = owner.reflect().getClassLoader().getResourceAsStream(resource)) {
                if (in == null) return found;
                new ClassReader(in)
                        .accept(
                                new ClassVisitor(Opcodes.ASM9) {
                                    @Override
                                    public MethodVisitor visitMethod(
                                            int access,
                                            String name,
                                            String descriptor,
                                            @Nullable String signature,
                                            String @Nullable [] exceptions) {
                                        return new HandlerScan(
                                                found.computeIfAbsent(name + descriptor, key -> new HashSet<>()));
                                    }
                                },
                                ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return found;
        }

        /**
         * Finds {@code throw caught}: a handler stores its exception in a local first, and a rethrow loads that local
         * just before {@code athrow}. A handler that wraps the exception throws a new one, which escapes on its own.
         */
        private static final class HandlerScan extends MethodVisitor {
            private final Set<String> rethrown;
            private final Map<Label, List<String>> handlers = new HashMap<>();
            private final Map<Integer, List<String>> caughtIn = new HashMap<>();
            private List<String> starting = List.of();
            private int loaded = -1;

            HandlerScan(Set<String> rethrown) {
                super(Opcodes.ASM9);
                this.rethrown = rethrown;
            }

            @Override
            public void visitTryCatchBlock(Label start, Label end, Label handler, @Nullable String type) {
                if (type != null)
                    handlers.computeIfAbsent(handler, key -> new ArrayList<>()).add(type.replace('/', '.'));
            }

            @Override
            public void visitLabel(Label label) {
                List<String> types = handlers.get(label);
                if (types != null) starting = types;
            }

            @Override
            public void visitVarInsn(int opcode, int local) {
                if (opcode == Opcodes.ASTORE) {
                    if (starting.isEmpty()) caughtIn.remove(local);
                    else caughtIn.put(local, starting);
                }
                starting = List.of();
                loaded = opcode == Opcodes.ALOAD ? local : -1;
            }

            @Override
            public void visitInsn(int opcode) {
                if (opcode == Opcodes.ATHROW) rethrown.addAll(caughtIn.getOrDefault(loaded, List.of()));
                other();
            }

            @Override
            public void visitIntInsn(int opcode, int operand) {
                other();
            }

            @Override
            public void visitTypeInsn(int opcode, String type) {
                other();
            }

            @Override
            public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
                other();
            }

            @Override
            public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
                other();
            }

            @Override
            public void visitInvokeDynamicInsn(
                    String name, String descriptor, Handle bootstrapMethodHandle, Object... bootstrapMethodArguments) {
                other();
            }

            @Override
            public void visitJumpInsn(int opcode, Label label) {
                other();
            }

            @Override
            public void visitLdcInsn(Object value) {
                other();
            }

            @Override
            public void visitIincInsn(int local, int increment) {
                other();
            }

            @Override
            public void visitTableSwitchInsn(int min, int max, Label dflt, Label... labels) {
                other();
            }

            @Override
            public void visitLookupSwitchInsn(Label dflt, int[] keys, Label[] labels) {
                other();
            }

            @Override
            public void visitMultiANewArrayInsn(String descriptor, int dimensions) {
                other();
            }

            private void other() {
                starting = List.of();
                loaded = -1;
            }
        }

        private static Set<JavaClass> caughtAround(JavaCodeUnit unit, JavaAccess<?> access) {
            return unit.getTryCatchBlocks().stream()
                    .filter(block -> block.getAccessesContainedInTryBlock().contains(access))
                    .map(TryCatchBlock::getCaughtThrowables)
                    .flatMap(Set::stream)
                    .collect(Collectors.toSet());
        }

        private static boolean settledBy(JavaClass type, Set<JavaClass> caught) {
            return caught.stream().anyMatch(other -> type.isAssignableTo(other.getName()));
        }

        /** The production code that a call can run: its target, and each implementation of an interface target. */
        private static Set<JavaCodeUnit> targets(JavaCall<?> call) {
            JavaClass owner = call.getTargetOwner();
            if (!owner.getPackageName().startsWith(BASE_PACKAGE)) return Set.of();
            Set<JavaCodeUnit> found = new HashSet<>();
            call.getTarget()
                    .resolveMember()
                    .filter(member -> inProduction(member.getOwner()))
                    .ifPresent(found::add);
            if (owner.isInterface() || owner.getModifiers().contains(JavaModifier.ABSTRACT)) {
                String[] parameters = call.getTarget().getRawParameterTypes().stream()
                        .map(JavaClass::getName)
                        .toArray(String[]::new);
                owner.getAllSubclasses().stream()
                        .filter(HephaestusArchitectureTest::inProduction)
                        .map(sub -> sub.tryGetMethod(call.getName(), parameters))
                        .flatMap(Optional::stream)
                        .forEach(found::add);
            }
            return found;
        }
    }
}
