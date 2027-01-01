package de.tum.cit.aet.hephaestus.architecture;

import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionKind;
import de.tum.cit.aet.hephaestus.context.commands.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.context.commands.contract.Messages;
import de.tum.cit.aet.hephaestus.context.commands.declared.DeclaredActions;
import de.tum.cit.aet.hephaestus.context.commands.integrations.scm.WorkComments;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentBatch;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyWriteFence;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyWriteResult;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.context.commands.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.context.commands.spi.ScmCommentReplySink;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryComment;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryCommentWriter;
import de.tum.cit.aet.hephaestus.context.commands.spi.SummaryReceipt;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.CopyCapability;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabMergeRequestDescriptor;
import de.tum.cit.aet.hephaestus.mentoring.board.BoardFeedbackStore;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.BoardFeedbackDoor;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackSendQueue;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackNotice;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.conversation.SlackNoticeActions;
import de.tum.cit.aet.hephaestus.reviews.spi.BoardFeedbackPort;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompleted;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.StringEntry;
import java.lang.reflect.Method;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Practice review admits results with their evidence. The Mentor writes and sends learner feedback (ADR 0160).
 * Only the Mentor's decision and the delivery path behind the gate call a door that composes or sends learner feedback.
 * A legacy path may still call a door until its removal checkpoint. Each such path is an entry in {@link
 * #LEGACY_SENDERS}. A caller that sends only fixed product text is an entry in {@link #STATUS_TEXT}, for the doors it
 * names only.
 * Only the owners in {@link #LEARNER_ACTIONS} name an outbox action that posts learner-visible text on Slack.
 */
class WorkPlaceDeliveryBoundaryArchTest extends HephaestusArchitectureTest {
    private static final String MENTOR = BASE_PACKAGE + ".mentoring.";

    private static final String CORE_ACTION = BASE_PACKAGE + ".context.commands.action.";
    private static final String DELIVERY = BASE_PACKAGE + ".mentoring.conversations.feedback.";
    private static final String DELIVERY_ADAPTER = BASE_PACKAGE + ".context.commands.adapter.";

    private static final String SLACK = BASE_PACKAGE + ".mentoring.integrations.slack.";
    private static final String WORK_ITEMS = BASE_PACKAGE + ".context.entities.items.scm.domain.item.";

    /**
     * A method that composes learner feedback or sends it, and the packages or the classes that may call it. A subtype's
     * method of the same name is the same door.
     */
    record Door(String owner, Set<String> methods, Set<String> callers) {}

    static final List<Door> DOORS = List.of(
            // The feedback of a board: its shared session decides, and nothing else reaches the store. So the end of a
            // review alone can write none.
            new Door(BoardFeedbackDoor.class.getName(), Set.of("write", "leave"), Set.of(DELIVERY + "WorkDoor")),
            new Door(
                    BoardFeedbackStore.class.getName(), Set.of("write"), Set.of(MENTOR + "sessions.BoardFeedbackDesk")),
            new Door(
                    BoardFeedbackPort.class.getName(),
                    Set.of("delivered"),
                    Set.of(MENTOR + "sessions.BoardFeedbackDesk")),
            new Door(
                    DELIVERY + "FeedbackSendQueue",
                    Set.of("queue", "follow"),
                    Set.of(DELIVERY, BASE_PACKAGE + ".reviews.feedback.", MENTOR)),
            new Door(
                    InlineCommentWriter.class.getName(),
                    Set.of("postPackage", "changeWords"),
                    // It posts and changes only a comment that a session proposed, through the outbox.
                    Set.of(WorkComments.class.getName())),
            new Door(
                    SummaryCommentWriter.class.getName(),
                    Set.of("updateSummary"),
                    Set.of(DELIVERY, BASE_PACKAGE + ".reviews.feedback.")),
            new Door(Messages.class.getName(), Set.of("want"), Set.of()),
            // A shared session decides, and this is its one way to the tool.
            new Door(DeclaredActions.class.getName(), Set.of("propose"), Set.of(DELIVERY + "WorkDoor")),
            // The one removal that no session decides: the author of the work asks for it.
            new Door(DeclaredActions.class.getName(), Set.of("takeBack"), Set.of(DELIVERY + "AuthorRemovals")),
            new Door(ScmCommentReplySink.class.getName(), Set.of("reply"), Set.of()),
            new Door(
                    SLACK + "conversation.SlackNoticeActions",
                    Set.of("reply"),
                    // The answer of a person's personal session, in their direct message.
                    Set.of(SLACK + "conversation.")),
            new Door(
                    SLACK + "messaging.SlackInteractiveReplyAdapter",
                    Set.of("sendEphemeralForWorkspace", "sendEphemeralForTeam"),
                    Set.of()));

    private static final String PROVIDER_ACTIONS = BASE_PACKAGE + ".context.integrations.";

    /**
     * The constant that holds each outbox action kind that posts learner-visible text, with the stored name of the
     * kind.
     */
    static final Map<String, String> KIND_CONSTANTS = Map.of(
            DELIVERY_ADAPTER + "ReviewCommandReplyAdapter.KIND", "REVIEW_COMMAND_REPLY",
            CORE_ACTION + "SlackMessageAdapter.NOTICE", "SLACK_NOTICE",
            CORE_ACTION + "SlackMessageAdapter.REMOVE", "SLACK_REMOVE");

    /**
     * The outbox action kinds that post learner-visible text, and the classes that may name them. A class names a kind
     * by its constant or by its stored name. A class that queues one of these actions names its kind, so no other class
     * can queue it. The declaration of a tool names the kinds of the tool, and it queues nothing.
     */
    static final Map<String, Set<String>> LEARNER_ACTIONS = Map.of(
            "REVIEW_COMMAND_REPLY",
            Set.of(
                    DELIVERY_ADAPTER + "ReviewCommandReplyAdapter",
                    PROVIDER_ACTIONS + "github.commands.GitHubActions",
                    PROVIDER_ACTIONS + "gitlab.commands.GitLabActions"),
            "SLACK_NOTICE",
            Set.of(
                    CORE_ACTION + "SlackMessageAdapter",
                    PROVIDER_ACTIONS + "slack.commands.SlackActions",
                    SLACK + "conversation.SlackNoticeActions",
                    SLACK + "conversation.SlackMessageContent",
                    SLACK + "conversation.SlackMessageConfiguration",
                    SLACK + "retention.SlackDataEraser"),
            "SLACK_REMOVE",
            Set.of(
                    CORE_ACTION + "SlackMessageAdapter",
                    PROVIDER_ACTIONS + "slack.commands.SlackActions",
                    SLACK + "conversation.SlackMessageContent",
                    SLACK + "conversation.SlackMessageConfiguration",
                    SLACK + "conversation.SlackReplyRemovals"));

    /** A legacy path that may call a door until its checkpoint removes it. Nested classes of the caller count too. */
    record Exemption(String caller, String path, String checkpoint) {}

    /** The marker of an exemption that has no removal checkpoint yet. It fails the test. */
    static final String NO_CHECKPOINT = "TODO";

    static final List<Exemption> LEGACY_SENDERS = List.of();

    /**
     * A caller that sends fixed product text, with no practice content, through the doors it names. It is not learner
     * feedback. A call to any other door counts as for any caller.
     */
    record StatusText(String caller, Set<String> doors, String text) {}

    static final List<StatusText> STATUS_TEXT = List.of(
            new StatusText(
                    DELIVERY_ADAPTER + "ReviewCommandReplyAdapter",
                    Set.of("ScmCommentReplySink.reply"),
                    "the answer to a review command that no feedback answers"),
            new StatusText(
                    SLACK + "events.SlackConversationService",
                    Set.of("SlackInteractiveReplyAdapter.sendEphemeralForWorkspace", "SlackNoticeActions.reply"),
                    "the input guard's refusals and replies in a Slack direct message, the account-link notice and the"
                            + " membership notices"),
            new StatusText(
                    SLACK + "events.SlackChannelJoinNoticeHandler",
                    Set.of("SlackInteractiveReplyAdapter.sendEphemeralForWorkspace"),
                    "the consent notice to a person who joins a read channel"),
            new StatusText(
                    SLACK + "interactivity.SlackInteractivityHandler",
                    Set.of(
                            "SlackInteractiveReplyAdapter.sendEphemeralForTeam",
                            "SlackInteractiveReplyAdapter.sendEphemeralForWorkspace"),
                    "the confirmation of a Slack opt-out and the answer that the weekly digest ended"));

    /** The item kinds that can receive feedback on the work. */
    private static final Set<String> ON_WORK_SURFACES = Set.of(
            GitLabMergeRequestDescriptor.class.getName(),
            WORK_ITEMS + "PullRequestItemDescriptor",
            WORK_ITEMS + "PullRequestReviewItemDescriptor");

    private static final Set<String> ON_WORK_COPIES =
            Set.of(CopyCapability.SUMMARY.name(), CopyCapability.LINE_NOTE.name());

    @Test
    void shouldLetOnlyTheMentorAndTheDeliveryPathWriteOrSendLearnerFeedback() {
        assertThat(unlisted(withoutStatusText(doorCallers(classes), STATUS_TEXT), listedSenders()))
                .as("a caller of a learner-feedback door outside the Mentor and the delivery path."
                        + " Send through the Mentor; do not add a parallel path")
                .isEmpty();
    }

    @Test
    void shouldKeepEachLegacyExemptionCurrentAndOnACheckpoint() {
        var listed = listedSenders();
        AllowlistEntries.assertEachNamesAClass(
                "The learner-feedback exemptions",
                Stream.concat(listed.stream(), STATUS_TEXT.stream().map(StatusText::caller))
                        .toList(),
                classes);
        assertThat(stale(doorCallers(classes).keySet(), listed))
                .as("exemptions that call no learner-feedback door any more; remove them")
                .isEmpty();
        assertThat(staleStatusText(doorCallers(classes), STATUS_TEXT))
                .as("status-text doors that their caller no longer calls; remove them")
                .isEmpty();
        assertThat(withoutCheckpoint(LEGACY_SENDERS))
                .as("legacy paths without a removal checkpoint")
                .isEmpty();
    }

    @Test
    void shouldGiveACopyOnTheWorkOnlyToTheWorkPlace() {
        assertThat(onWorkSurfaces(classes))
                .as("item kinds that declare a copy on the work")
                .containsExactlyElementsOf(new TreeSet<>(ON_WORK_SURFACES));
    }

    @Test
    void shouldNameALearnerVisibleSlackActionOnlyInItsOwners() {
        assertThat(actionReaders(classes, LEARNER_ACTIONS))
                .as("classes that name an action kind that posts learner-visible text on Slack")
                .isEqualTo(new TreeMap<>(LEARNER_ACTIONS));
    }

    @Test
    void flagsADoorCallerThatIsNotOnTheList() {
        assertThat(unlisted(doorCallers(FIXTURES), listedSenders()))
                .containsOnlyKeys(
                        UnlistedSender.class.getName(),
                        LegacyRelay.class.getName(),
                        WorkPlaceShortcut.class.getName(),
                        SendsThroughAnImplementation.class.getName(),
                        PassesAMethodReference.class.getName(),
                        TakesBackAnAction.class.getName(),
                        FindingsToSlack.class.getName(),
                        StatusTextWithinItsDoor.class.getName(),
                        StatusTextBeyondItsDoor.class.getName());
    }

    @Test
    void flagsAStatusTextCallerOnlyForADoorItsEntryDoesNotName() {
        var statusText = List.of(
                new StatusText(StatusTextWithinItsDoor.class.getName(), Set.of("SlackNoticeActions.reply"), "fixed"),
                new StatusText(StatusTextBeyondItsDoor.class.getName(), Set.of("SlackNoticeActions.reply"), "fixed"));
        assertThat(withoutStatusText(doorCallers(FIXTURES), statusText))
                .doesNotContainKey(StatusTextWithinItsDoor.class.getName())
                .containsEntry(StatusTextBeyondItsDoor.class.getName(), Set.of("ScmCommentReplySink.reply"));
    }

    @Test
    void flagsAStatusTextDoorThatItsCallerNoLongerCalls() {
        var within = StatusTextWithinItsDoor.class.getName();
        assertThat(staleStatusText(
                        doorCallers(FIXTURES),
                        List.of(new StatusText(
                                within, Set.of("SlackNoticeActions.reply", "ScmCommentReplySink.reply"), "fixed"))))
                .containsExactly(within + " ScmCommentReplySink.reply");
    }

    @Test
    void flagsALearnerVisibleSlackActionOutsideItsOwners() {
        assertThat(actionReaders(FIXTURES, LEARNER_ACTIONS))
                .isEqualTo(Map.of(
                        "SLACK_NOTICE",
                        Set.of(QueuesASlackNotice.class.getName(), NamesANoticeByItsStoredName.class.getName())));
    }

    @Test
    void flagsAnExemptionThatIsGoneOrHasNoCheckpoint() {
        var gone = MENTOR + "RetiredSender";
        assertThat(stale(doorCallers(FIXTURES).keySet(), Set.of(UnlistedSender.class.getName(), gone)))
                .containsExactly(gone);
        assertThatThrownBy(() -> AllowlistEntries.assertEachNamesAClass("A fixture list", List.of(gone), FIXTURES))
                .isInstanceOf(AssertionError.class);
        assertThat(withoutCheckpoint(List.of(
                        new Exemption(gone, "a marked path", NO_CHECKPOINT + ": name the checkpoint"),
                        new Exemption(UnlistedSender.class.getName(), "a blank path", " "),
                        new Exemption(LegacyRelay.class.getName(), "a named path", "removed by #1"))))
                .containsExactly(gone, UnlistedSender.class.getName());
    }

    @Test
    void flagsACopyOnTheWorkOutsideTheWorkPlace() {
        assertThat(onWorkSurfaces(FIXTURES))
                .containsExactlyInAnyOrder(
                        IssueLikeSurface.class.getName(),
                        IssueLikeSurfaceInAField.class.getName(),
                        IssueLikeSurfaceFromAHolder.class.getName(),
                        InheritsASummary.class.getName(),
                        DefaultsToASummary.class.getName());
    }

    @Test
    void flagsAWorkPlaceProducerThatReachesADoorDirectlyOrThroughALegacyCaller() {
        var shortcut = WorkPlaceShortcut.class.getName();
        assertThat(workPlaceWirings(FIXTURES, type -> type.getName().equals(shortcut)))
                .containsExactlyInAnyOrder(
                        shortcut + " -> LegacyRelay.publish",
                        shortcut + " -> LegacyRelay.publishLater",
                        shortcut + " -> InlineCommentWriter.postPackage");
    }

    private static Set<String> listedSenders() {
        var listed = new TreeSet<String>();
        LEGACY_SENDERS.forEach(exemption -> listed.add(exemption.caller()));
        return listed;
    }

    /** The classes that call a door from outside the door's callers, with the doors they call. */
    static Map<String, Set<String>> doorCallers(JavaClasses scope) {
        var callers = new TreeMap<String, Set<String>>();
        for (var type : scope) {
            for (var access : accessesFrom(type.getMethodCallsFromSelf(), type.getMethodReferencesFromSelf())) {
                door(access)
                        .filter(door -> !permitted(door, access))
                        .ifPresent(door -> callers.computeIfAbsent(type.getName(), name -> new TreeSet<>())
                                .add(door.owner().substring(door.owner().lastIndexOf('.') + 1) + "."
                                        + access.getName()));
            }
        }
        return callers;
    }

    /** The callers' door calls without those that a status-text entry names for its own caller. */
    static Map<String, Set<String>> withoutStatusText(Map<String, Set<String>> callers, List<StatusText> statusText) {
        var remaining = new TreeMap<String, Set<String>>();
        callers.forEach((caller, doors) -> {
            var left = new TreeSet<>(doors);
            statusText.stream()
                    .filter(status -> covers(Set.of(status.caller()), caller))
                    .forEach(status -> left.removeAll(status.doors()));
            if (!left.isEmpty()) remaining.put(caller, left);
        });
        return remaining;
    }

    static Map<String, Set<String>> unlisted(Map<String, Set<String>> callers, Set<String> listed) {
        var unlisted = new TreeMap<>(callers);
        unlisted.keySet().removeIf(caller -> covers(listed, caller));
        return unlisted;
    }

    /** Each status-text door, as {@code caller door}, that the caller and its nested classes no longer call. */
    static Set<String> staleStatusText(Map<String, Set<String>> callers, List<StatusText> statusText) {
        var stale = new TreeSet<String>();
        for (var status : statusText) {
            var called = new TreeSet<String>();
            callers.forEach((caller, doors) -> {
                if (covers(Set.of(status.caller()), caller)) called.addAll(doors);
            });
            for (var door : status.doors()) if (!called.contains(door)) stale.add(status.caller() + " " + door);
        }
        return stale;
    }

    static Set<String> stale(Set<String> callers, Set<String> listed) {
        var stale = new TreeSet<String>();
        for (var entry : listed) {
            if (callers.stream().noneMatch(caller -> covers(Set.of(entry), caller))) stale.add(entry);
        }
        return stale;
    }

    static List<String> withoutCheckpoint(List<Exemption> exemptions) {
        return exemptions.stream()
                .filter(exemption -> exemption.checkpoint().isBlank()
                        || exemption.checkpoint().contains(NO_CHECKPOINT))
                .map(Exemption::caller)
                .toList();
    }

    /**
     * The classes that name each guarded action kind, by kind. A class names a kind when it reads the constant that
     * holds it, or when it holds the stored name as text, from which it could build the kind or look it up. A nested
     * class counts as the listed class that encloses it, so the result equals the owners exactly when no other class
     * names a kind and every owner still does.
     */
    static Map<String, Set<String>> actionReaders(JavaClasses scope, Map<String, Set<String>> owners) {
        var readers = new TreeMap<String, Set<String>>();
        for (var type : scope) {
            for (var kind : kindsNamed(type)) {
                if (!owners.containsKey(kind)) continue;
                readers.computeIfAbsent(kind, name -> new TreeSet<>()).add(ownerOf(type, owners.get(kind)));
            }
        }
        return readers;
    }

    /** The listed owner that is the class or encloses it, or else the class: a separate class never borrows a name. */
    private static String ownerOf(JavaClass type, Set<String> owners) {
        for (Optional<JavaClass> scope = Optional.of(type);
                scope.isPresent();
                scope = scope.get().getEnclosingClass()) {
            if (owners.contains(scope.get().getName())) return scope.get().getName();
        }
        return type.getName();
    }

    private static Set<String> kindsNamed(JavaClass type) {
        var kinds = new TreeSet<String>();
        for (var access : type.getFieldAccessesFromSelf()) {
            String kind = KIND_CONSTANTS.get(access.getTargetOwner().getName() + "." + access.getName());
            if (kind != null) kinds.add(kind);
        }
        // ArchUnit does not show the text constants of a class, so the class file tells them.
        for (var entry : ClassFile.of().parse(classBytes(type)).constantPool()) {
            if (entry instanceof StringEntry text && KIND_CONSTANTS.containsValue(text.stringValue()))
                kinds.add(text.stringValue());
        }
        return kinds;
    }

    private static byte[] classBytes(JavaClass type) {
        try (var in = type.getSource().orElseThrow().getUri().toURL().openStream()) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The classes whose copy capabilities include a copy on the work. It asks each class that declares {@code
     * copyCapabilities()} for its set, so the result does not depend on how the class builds it. Such a class needs a
     * constructor without arguments.
     */
    static Set<String> onWorkSurfaces(JavaClasses scope) {
        var surfaces = new TreeSet<String>();
        for (var type : scope) {
            if (type.isInterface()
                    || type.getModifiers().contains(JavaModifier.ABSTRACT)
                    || type.getAllMethods().stream()
                            .noneMatch(method -> method.getName().equals("copyCapabilities")
                                    && method.getRawParameterTypes().isEmpty())) continue;
            if (copyCapabilities(type.reflect()).stream().anyMatch(copy -> ON_WORK_COPIES.contains(copy.name())))
                surfaces.add(type.getName());
        }
        return surfaces;
    }

    private static Set<CopyCapability> copyCapabilities(Class<?> type) {
        try {
            var constructor = type.getDeclaredConstructor();
            constructor.setAccessible(true);
            var method = copyCapabilitiesMethod(type);
            method.setAccessible(true);
            var capabilities = new TreeSet<CopyCapability>();
            for (var capability : (Collection<?>) method.invoke(constructor.newInstance()))
                capabilities.add((CopyCapability) capability);
            return capabilities;
        } catch (ReflectiveOperationException e) {
            throw new LinkageError(
                    type.getName() + " needs a constructor without arguments, so the check can ask for its copies", e);
        }
    }

    /** The class's {@code copyCapabilities()}, its own, a superclass's or an interface's default. */
    private static Method copyCapabilitiesMethod(Class<?> type) throws NoSuchMethodException {
        for (Class<?> declaring = type; declaring != null; declaring = declaring.getSuperclass()) {
            for (var method : declaring.getDeclaredMethods()) {
                if (method.getName().equals("copyCapabilities") && method.getParameterCount() == 0) return method;
            }
        }
        return type.getMethod("copyCapabilities");
    }

    /**
     * The calls of the producer to a door, or to a method that reaches a door. A method reaches a door when it calls
     * one, or calls a method of its own class that reaches one. ArchUnit counts a lambda body as part of its method. The
     * check does not follow a call from that method into a third class, or into an interface's implementations.
     */
    static Set<String> workPlaceWirings(JavaClasses scope, Predicate<JavaClass> producer) {
        var relays = new HashSet<JavaCodeUnit>();
        for (var type : scope) {
            for (var unit : type.getCodeUnits()) {
                if (accessesFrom(unit.getMethodCallsFromSelf(), unit.getMethodReferencesFromSelf()).stream()
                        .anyMatch(access -> door(access).isPresent())) relays.add(unit);
            }
        }
        boolean grew = true;
        while (grew) {
            grew = false;
            for (var type : scope) {
                for (var unit : type.getCodeUnits()) {
                    if (!relays.contains(unit)
                            && accessesFrom(unit.getMethodCallsFromSelf(), unit.getMethodReferencesFromSelf()).stream()
                                    .anyMatch(access -> access.getTargetOwner().equals(type)
                                            && access.getTarget()
                                                    .resolveMember()
                                                    .filter(relays::contains)
                                                    .isPresent())) {
                        relays.add(unit);
                        grew = true;
                    }
                }
            }
        }
        var wirings = new TreeSet<String>();
        for (var type : scope) {
            if (!producer.test(type)) continue;
            for (var access : accessesFrom(type.getMethodCallsFromSelf(), type.getMethodReferencesFromSelf())) {
                boolean relay = access.getTarget()
                        .resolveMember()
                        .filter(relays::contains)
                        .isPresent();
                if (door(access).isPresent() || relay)
                    wirings.add(
                            type.getName() + " -> " + access.getTargetOwner().getSimpleName() + "." + access.getName());
            }
        }
        return wirings;
    }

    private static List<JavaAccess<?>> accessesFrom(
            Collection<? extends JavaAccess<?>> calls, Collection<? extends JavaAccess<?>> references) {
        var accesses = new ArrayList<JavaAccess<?>>(calls);
        accesses.addAll(references);
        return accesses;
    }

    private static Optional<Door> door(JavaAccess<?> access) {
        return DOORS.stream()
                .filter(door -> door.methods().contains(access.getName())
                        && access.getTargetOwner().isAssignableTo(door.owner()))
                .findFirst();
    }

    private static boolean permitted(Door door, JavaAccess<?> access) {
        var origin = access.getOriginOwner();
        return origin.equals(access.getTargetOwner())
                || door.callers().stream()
                        .anyMatch(prefix -> origin.getName().equals(prefix)
                                || ((origin.getPackageName() + ".").startsWith(prefix)
                                        && (!prefix.equals(MENTOR)
                                                || (MentoringModules.holds(origin.getName())
                                                        && !(origin.getPackageName() + ".")
                                                                .startsWith(MENTOR + "relationship.")))));
    }

    private static boolean covers(Set<String> listed, String caller) {
        return listed.stream().anyMatch(entry -> caller.equals(entry) || caller.startsWith(entry + "$"));
    }

    private static final JavaClasses FIXTURES = new ClassFileImporter().importClasses(fixtureClasses());

    /** The fixtures, and the synthetic classes that javac writes for them, such as the map of a switch on an enum. */
    private static List<Class<?>> fixtureClasses() {
        var fixtures = new ArrayList<Class<?>>(List.of(
                UnlistedSender.class,
                LegacyRelay.class,
                WorkPlaceShortcut.class,
                IssueLikeSurface.class,
                FixtureWriter.class,
                SendsThroughAnImplementation.class,
                PassesAMethodReference.class,
                TakesBackAnAction.class,
                FindingsToSlack.class,
                QueuesASlackNotice.class,
                StatusTextWithinItsDoor.class,
                StatusTextBeyondItsDoor.class,
                NamesANoticeByItsStoredName.class,
                IssueLikeSurfaceInAField.class,
                IssueLikeSurfaceFromAHolder.class,
                SummaryBase.class,
                InheritsASummary.class,
                SummaryByDefault.class,
                DefaultsToASummary.class));
        for (int number = 1; ; number++) {
            try {
                var type = Class.forName(WorkPlaceDeliveryBoundaryArchTest.class.getName() + "$" + number);
                if (type.isSynthetic()) fixtures.add(type);
            } catch (ClassNotFoundException ignored) {
                return fixtures;
            }
        }
    }

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    abstract static class FixtureWriter implements SummaryCommentWriter {}

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class SendsThroughAnImplementation {
        CopyUpdateReceipt update(
                FixtureWriter writer, CommentTarget target, SummaryReceipt existing, SummaryComment content) {
            return writer.updateSummary(target, existing, content);
        }
    }

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class PassesAMethodReference {
        BiConsumer<Long, UUID> deliverLater(BoardFeedbackPort port) {
            return port::delivered;
        }
    }

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class TakesBackAnAction {
        void remove(DeclaredActions actions) {
            actions.takeBack(1L, "key", Instant.EPOCH);
        }
    }

    /** A practice review listener that sends its findings as a Slack direct message. */
    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class FindingsToSlack {
        void on(ReviewCompleted completed, SlackNoticeActions notices) {
            notices.reply(
                    completed.workspaceId(),
                    "team",
                    "learner",
                    null,
                    new SlackNotice("direct", null, "1", "the review's findings", false));
        }
    }

    /** Sends fixed text through the one door that its status-text entry names. */
    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class StatusTextWithinItsDoor {
        void notice(SlackNoticeActions notices) {
            notices.reply(1L, "team", "learner", null, new SlackNotice("direct", null, "1", "fixed text", false));
        }
    }

    /** Sends fixed text through its door, and also answers on the work, which its entry does not name. */
    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class StatusTextBeyondItsDoor {
        void notice(SlackNoticeActions notices, ScmCommentReplySink work, ScmCommentReplySink.Target comment) {
            notices.reply(1L, "team", "learner", null, new SlackNotice("direct", null, "1", "fixed text", false));
            work.reply(1L, 1L, comment, "fixed text");
        }
    }

    /** Names {@code SLACK_NOTICE} only by its stored name. */
    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class NamesANoticeByItsStoredName {
        String kind() {
            return "SLACK_NOTICE";
        }
    }

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class QueuesASlackNotice {
        ActionKind kind() {
            return SlackMessageAdapter.NOTICE;
        }
    }

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class UnlistedSender {
        void send(FeedbackSendQueue queue) {
            queue.queue(mock(Feedback.class), FeedbackSendAction.POST, FeedbackSendState.PENDING);
        }
    }

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class LegacyRelay {
        public void publish(FeedbackSendQueue queue) {
            apply(queue);
        }

        public void publishLater(FeedbackSendQueue queue) {
            Runnable later = () -> apply(queue);
            later.run();
        }

        private void apply(FeedbackSendQueue queue) {
            queue.queue(mock(Feedback.class), FeedbackSendAction.POST, FeedbackSendState.PENDING);
        }
    }

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class WorkPlaceShortcut {
        void throughTheRelay(LegacyRelay relay, FeedbackSendQueue queue) {
            relay.publish(queue);
        }

        void laterThroughTheRelay(LegacyRelay relay, FeedbackSendQueue queue) {
            relay.publishLater(queue);
        }

        CopyWriteResult onTheWork(
                InlineCommentWriter writer, CommentTarget target, CommentBatch publication, CopyWriteFence fence) {
            return writer.postPackage(target, publication, fence);
        }
    }

    /** Declares a summary through a set that its static initializer builds. */
    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class IssueLikeSurfaceInAField {
        private static final Set<CopyCapability> CAPABILITIES = Set.of(CopyCapability.SUMMARY);

        Set<CopyCapability> copyCapabilities() {
            return CAPABILITIES;
        }
    }

    /** Declares a summary through a set that a nested holder class builds. */
    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class IssueLikeSurfaceFromAHolder {
        Set<CopyCapability> copyCapabilities() {
            return Copies.CAPABILITIES;
        }

        private static final class Copies {
            private static final Set<CopyCapability> CAPABILITIES = Set.of(CopyCapability.SUMMARY);
        }
    }

    /** A descriptor base that declares a summary for its subclasses. */
    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    abstract static class SummaryBase {
        Set<CopyCapability> copyCapabilities() {
            return Set.of(CopyCapability.SUMMARY);
        }
    }

    /** Inherits a summary from its abstract base. */
    static final class InheritsASummary extends SummaryBase {}

    /** An interface whose default method declares a summary. */
    interface SummaryByDefault {
        default Set<CopyCapability> copyCapabilities() {
            return Set.of(CopyCapability.SUMMARY);
        }
    }

    /** Takes a summary from its interface's default method. */
    static final class DefaultsToASummary implements SummaryByDefault {}

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class IssueLikeSurface {
        Set<CopyCapability> copyCapabilities() {
            return Set.of(CopyCapability.SUMMARY);
        }
    }
}
