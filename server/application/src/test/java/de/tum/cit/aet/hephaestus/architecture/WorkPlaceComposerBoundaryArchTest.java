package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.belongToAnyOf;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaConstructorCall;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import de.tum.cit.aet.hephaestus.core.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.CopyUpdateReceipt;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.CopyWriteFence;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.CopyWriteResult;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.LineNoteWriter;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.OnWorkPackage;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.ScmCommentReplySink;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.SummaryContent;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.SummaryHandle;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.SummaryWriter;
import de.tum.cit.aet.hephaestus.integration.slack.conversation.SlackNotice;
import de.tum.cit.aet.hephaestus.integration.slack.conversation.SlackNoticeActions;
import de.tum.cit.aet.hephaestus.mentor.agent.handler.CompositionAdmissions;
import de.tum.cit.aet.hephaestus.mentor.agent.handler.FeedbackCompositionService;
import de.tum.cit.aet.hephaestus.mentor.agent.handler.composition.FeedbackPackage;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDraft;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.text.ComposedFeedback;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.text.FeedbackTextPolicy;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.PreparedPackage;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.ReviewCompleted;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.TeamFeedbackPort;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.CopyCapability;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.CodeModel;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeDynamicInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDesc;
import java.lang.constant.DynamicConstantDesc;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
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
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/**
 * The work-place composer writes where a team reads, so it reads only scoped work and public observations (ADR 0121
 * decisions 4, 5 and 12). Its side, the handoff it reads, the composer and the on-work turn, never reaches a private
 * source or a write path, not even through another class. Only the scope builds a handoff, so the scope is the one
 * place that decides what the public writer may read.
 *
 * <p>Practice review admits results with their evidence. It does not compose or send learner feedback itself (ADR 0160).
 * Only the Mentor's decision and the delivery path behind the gate call a door that composes or sends learner feedback.
 * A legacy path may still call a door until its removal checkpoint. Each such path is an entry in {@link
 * #LEGACY_SENDERS}. A caller that sends only fixed product text is an entry in {@link #STATUS_TEXT}, for the doors it
 * names only. The work-place producer has no entry: it goes through the Mentor's inbox.
 * Only the owners in {@link #LEARNER_ACTIONS} name an outbox action that posts learner-visible text on Slack.
 */
class WorkPlaceComposerBoundaryArchTest extends HephaestusArchitectureTest {
    private static final String COMPOSER = BASE_PACKAGE + ".mentor.agent.composer.";

    private static final DescribedPredicate<JavaClass> REVIEW_HANDLER =
            resideInAnyPackage(BASE_PACKAGE + ".[mentor.agent.handler|reviews.agent.handler]..");

    /** The classes the work-place composer runs on, with their nested types: the scope reads what the seal hands it. */
    private static final Set<String> COMPOSER_SIDE =
            Set.of("WorkPlaceComposer", "WorkPlaceHandoff", "WorkPlaceScope", "OnWorkTurn", "PlaceTools");

    private static final DescribedPredicate<JavaClass> WORK_PLACE_COMPOSER = DescribedPredicate.describe(
            "the work-place composer, its scope, its handoff and the on-work turn",
            type -> named(type, COMPOSER, COMPOSER_SIDE));

    /** The legacy composition's private half and its custody: the admission, the private read, the basis. */
    private static final Set<String> LEGACY_COMPOSITION = Set.of(
            "PrivateFeedback",
            "Admission",
            "ComposerTurns",
            "CompositionSessions",
            "CompositionPlans",
            "CompositionClosing",
            "ComposerRequests",
            "ComposerStreamAnswer",
            "ComposerTranscript",
            "ComposerTranscriptPart",
            "ComposerTranscriptPartRepository");

    private static final DescribedPredicate<JavaClass> PRIVATE_OR_WRITING = resideInAnyPackage(
                    BASE_PACKAGE + ".[mentor.conversation|operations.conversation]..",
                    BASE_PACKAGE + ".[agentruns.conversation|mentor.agent.conversation]..",
                    BASE_PACKAGE + ".[accounts|accounts.adapter..|accounts.spi..]",
                    BASE_PACKAGE + ".delivery.notification..",
                    BASE_PACKAGE + ".mentor.relationship..",
                    BASE_PACKAGE + ".reviews.practices.profile..",
                    BASE_PACKAGE + ".reviews.practices.review.admission..",
                    BASE_PACKAGE + ".mentor.practices.weeklydigest..",
                    BASE_PACKAGE + ".[agentruns.job|mentor.agent.job|reviews.agent.job]..",
                    BASE_PACKAGE + ".core.action..",
                    BASE_PACKAGE
                            + ".[agentruns.integration|connections.integration|delivery.integration|integration|mentor.integration|reviews.integration|work.integration|workspaces.integration]..")
            .or(resideInAnyPackage(BASE_PACKAGE + ".[mentor.practices.feedback|reviews.practices.feedback]..")
                    .and(not(belongToAnyOf(FeedbackTextPolicy.class, ComposedFeedback.class))))
            // The composer may use the package record of the review handler, which reads nothing.
            .or(REVIEW_HANDLER.and(not(belongToAnyOf(FeedbackPackage.class))))
            .or(DescribedPredicate.describe(
                    "the legacy composition's private half", type -> named(type, COMPOSER, LEGACY_COMPOSITION)));

    private static final String MENTOR = BASE_PACKAGE + ".mentor.";

    private static final String CONVERSATION = BASE_PACKAGE + ".mentor.conversation.";
    private static final String CONVERSATION_HOST = BASE_PACKAGE + ".mentor.agent.conversation.host.";
    private static final String CONVERSATION_SPI = BASE_PACKAGE + ".mentor.conversation.spi.";
    private static final String CORE_ACTION = BASE_PACKAGE + ".core.action.";
    private static final String PRACTICES_REVIEW = BASE_PACKAGE + ".reviews.practices.review.";
    private static final String REVIEWS_SPI = BASE_PACKAGE + ".reviews.practices.spi.";
    private static final String PRACTICES_SPI = BASE_PACKAGE + ".mentor.practices.spi.";

    private static final String DELIVERY = BASE_PACKAGE + ".mentor.practices.feedback.";

    private static final String INTEGRATION = BASE_PACKAGE + ".integration.";

    /**
     * A method that composes learner feedback or sends it, and the packages that may call it. A subtype's method of the
     * same name is the same door.
     */
    record Door(String owner, Set<String> methods, Set<String> callers) {}

    static final List<Door> DOORS = List.of(
            new Door(PRACTICES_SPI + "OnWorkFeedback", Set.of("submit"), Set.of(MENTOR)),
            new Door(REVIEWS_SPI + "TeamFeedbackPort", Set.of("delivered"), Set.of(MENTOR)),
            new Door(CONVERSATION_SPI + "TeamPlacePosts", Set.of("post", "tryPost"), Set.of(MENTOR)),
            new Door(PRACTICES_SPI + "PracticeAdviceWrites", Set.of("revise"), Set.of(MENTOR)),
            new Door(PRACTICES_SPI + "TeamGuidanceWrites", Set.of("revise"), Set.of(MENTOR)),
            new Door(CONVERSATION + "ConversationEntryService", Set.of("append", "appendOnce"), Set.of(MENTOR)),
            new Door(
                    PRACTICES_SPI + "FeedbackStore",
                    Set.of("prepareAll", "decide", "retry"),
                    Set.of(DELIVERY, BASE_PACKAGE + ".reviews.practices.feedback.")),
            new Door(
                    PRACTICES_SPI + "FeedbackRepair",
                    Set.of("prepare"),
                    Set.of(DELIVERY, BASE_PACKAGE + ".reviews.practices.feedback.")),
            new Door(
                    PRACTICES_SPI + "ConversationClaims",
                    Set.of("claimConversationCopy"),
                    Set.of(DELIVERY, BASE_PACKAGE + ".reviews.practices.feedback.")),
            new Door(
                    DELIVERY + "delivery.FeedbackPreparationService",
                    Set.of("prepare"),
                    Set.of(DELIVERY, BASE_PACKAGE + ".reviews.practices.feedback.", MENTOR)),
            new Door(
                    DELIVERY + "FeedbackSendQueue",
                    Set.of("queue", "queueBySeal", "follow"),
                    Set.of(DELIVERY, BASE_PACKAGE + ".reviews.practices.feedback.", MENTOR)),
            new Door(FeedbackCompositionService.class.getName(), Set.of("prepare", "repair"), Set.of()),
            new Door(
                    LineNoteWriter.class.getName(),
                    Set.of("postPackage", "restore", "editOwn"),
                    Set.of(DELIVERY, BASE_PACKAGE + ".reviews.practices.feedback.")),
            new Door(
                    SummaryWriter.class.getName(),
                    Set.of("updateSummary"),
                    Set.of(DELIVERY, BASE_PACKAGE + ".reviews.practices.feedback.")),
            new Door(ScmCommentReplySink.class.getName(), Set.of("reply"), Set.of()),
            new Door(INTEGRATION + "slack.conversation.SlackNoticeActions", Set.of("reply"), Set.of()),
            new Door(
                    INTEGRATION + "slack.messaging.SlackInteractiveReplyAdapter",
                    Set.of("sendEphemeralForWorkspace", "sendEphemeralForTeam"),
                    Set.of()));

    private static final String ACTION_KIND = CORE_ACTION + "ActionKind";

    private static final ClassDesc SWITCH_BOOTSTRAPS = ClassDesc.of("java.lang.runtime.SwitchBootstraps");

    /**
     * The outbox action kinds that post learner-visible text on Slack, and the classes that may name them. {@code
     * ActionRequest} names every kind to choose its delivery-key prefix. A class that
     * queues one of these actions names its kind, so no other class can queue it.
     */
    static final Map<String, Set<String>> LEARNER_ACTIONS = Map.of(
            "SLACK_NOTICE",
            Set.of(
                    CORE_ACTION + "ActionRequest",
                    INTEGRATION + "slack.conversation.SlackNoticeActions",
                    INTEGRATION + "slack.conversation.SlackNoticeAdapter",
                    INTEGRATION + "slack.retention.SlackWorkspaceContentEraser"),
            "SLACK_POST",
            Set.of(
                    CORE_ACTION + "ActionRequest",
                    CONVERSATION + "ConversationSlackReplies",
                    INTEGRATION + "slack.conversation.SlackPostAdapter"),
            "MENTOR_EFFECT",
            Set.of(
                    CORE_ACTION + "ActionRequest",
                    MENTOR + "runtime.MentorEffects",
                    INTEGRATION + "slack.conversation.MentorSlackEffectAdapter",
                    INTEGRATION + "slack.retention.SlackWorkspaceContentEraser"));

    /** A legacy path that may call a door until its checkpoint removes it. Nested classes of the caller count too. */
    record Exemption(String caller, String path, String checkpoint) {}

    /** The marker of an exemption that has no removal checkpoint yet. It fails the test. */
    static final String NO_CHECKPOINT = "TODO";

    private static final String LEGACY_DRAIN = "ADR 0121 step 4 drains and deletes REVIEW_COMPOSE (ADR 0160 d6 step 5)";

    static final List<Exemption> LEGACY_SENDERS = List.of(
            new Exemption(
                    CompositionAdmissions.class.getName(),
                    "the legacy composer's package and repair, for the work, the practice page and conversation",
                    LEGACY_DRAIN),
            new Exemption(
                    FeedbackCompositionService.class.getName(),
                    "the legacy composer's feedback store and quiet correction",
                    LEGACY_DRAIN),
            new Exemption(
                    CONVERSATION_HOST + "ConversationTurnContexts",
                    "the legacy conversation turn shows ready feedback",
                    "ADR 0158 decision 11 moves each conversation route to the Mentor, and the legacy consumer drains"));

    /**
     * A caller that sends fixed product text, with no practice content, through the doors it names. It is not learner
     * feedback. A call to any other door counts as for any caller.
     */
    record StatusText(String caller, Set<String> doors, String text) {}

    static final List<StatusText> STATUS_TEXT = List.of(
            new StatusText(
                    PRACTICES_REVIEW + "ReviewCommandListener",
                    Set.of("ScmCommentReplySink.reply"),
                    "the answer to a review command that judged nothing"),
            new StatusText(
                    INTEGRATION + "slack.events.SlackConversationService",
                    Set.of("SlackInteractiveReplyAdapter.sendEphemeralForWorkspace", "SlackNoticeActions.reply"),
                    "the input guard's refusals and replies in a Slack direct message, the account-link notice and the"
                            + " membership notices"),
            new StatusText(
                    INTEGRATION + "slack.events.SlackChannelJoinNoticeHandler",
                    Set.of("SlackInteractiveReplyAdapter.sendEphemeralForWorkspace"),
                    "the consent notice to a person who joins a read channel"),
            new StatusText(
                    INTEGRATION + "slack.interactivity.SlackInteractivityHandler",
                    Set.of(
                            "SlackInteractiveReplyAdapter.sendEphemeralForTeam",
                            "SlackInteractiveReplyAdapter.sendEphemeralForWorkspace"),
                    "the confirmation of a Slack opt-out and the answer that the weekly digest ended"));

    /** The item kinds of the work place: their copy on the work is the Mentor's to decide after the cutover. */
    private static final Set<String> WORK_PLACE_SURFACES = Set.of(
            INTEGRATION + "scm.domain.item.PullRequestItemDescriptor",
            INTEGRATION + "scm.domain.item.PullRequestReviewItemDescriptor");

    private static final Set<String> ON_WORK_COPIES =
            Set.of(CopyCapability.SUMMARY.name(), CopyCapability.LINE_NOTE.name());

    /** Whether the class is the producer that ADR 0160 d4 sends through the Mentor's inbox, or one of its nested types. */
    private static boolean isWorkPlaceProducer(JavaClass type) {
        var name = type.getName();
        return name.startsWith(COMPOSER + "WorkPlace")
                || name.startsWith(COMPOSER + "OnWorkTurn")
                || (REVIEW_HANDLER.test(type) && name.contains(".WorkPlace"));
    }

    private static boolean named(JavaClass type, String prefix, Set<String> names) {
        return names.stream()
                .anyMatch(name ->
                        type.getName().equals(prefix + name) || type.getName().startsWith(prefix + name + "$"));
    }

    @Test
    void shouldKeepTheWorkPlaceComposerAwayFromPrivateSourcesAndWritePaths() {
        noClasses()
                .that(WORK_PLACE_COMPOSER)
                .should()
                .transitivelyDependOnClassesThat(PRIVATE_OR_WRITING)
                .because("a teammate never reads a person's private data, and a shadow composer never writes")
                .check(classes);
    }

    @Test
    void shouldBuildAWorkPlaceHandoffOnlyInItsScope() {
        noClasses()
                .that(DescribedPredicate.describe(
                        "are not the work-place scope", type -> !type.getName().equals(COMPOSER + "WorkPlaceScope")))
                .should()
                .callConstructorWhere(DescribedPredicate.describe(
                        "constructs a work-place handoff",
                        (JavaConstructorCall call) ->
                                call.getTargetOwner().getName().equals(COMPOSER + "WorkPlaceHandoff")))
                .because("the scope is the one place that decides what the public writer reads")
                .check(classes);
    }

    @Test
    void shouldLetOnlyTheMentorAndTheDeliveryPathComposeOrSendLearnerFeedback() {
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
                .containsExactlyElementsOf(new TreeSet<>(WORK_PLACE_SURFACES));
    }

    @Test
    void shouldKeepTheWorkPlaceProducerOffEveryDoor() {
        var producer = new ArrayList<String>();
        for (var type : classes) if (isWorkPlaceProducer(type)) producer.add(type.getName());
        assertThat(producer)
                .as("the work-place producer's classes; rename the predicate with them")
                .isNotEmpty();
        assertThat(workPlaceWirings(classes, WorkPlaceComposerBoundaryArchTest::isWorkPlaceProducer))
                .as("the work-place producer reaches the learner through the Mentor's inbox only")
                .isEmpty();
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
                        MentorDoorFromOutside.class.getName(),
                        LegacyRelay.class.getName(),
                        WorkPlaceShortcut.class.getName(),
                        SendsThroughAnImplementation.class.getName(),
                        PassesAMethodReference.class.getName(),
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
                .containsEntry(StatusTextBeyondItsDoor.class.getName(), Set.of("ConversationEntryService.append"));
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
                        Set.of(
                                QueuesASlackNotice.class.getName(),
                                SwitchesToQueueANotice.class.getName(),
                                SwitchesWithANullCase.class.getName(),
                                MatchesANoticePattern.class.getName())));
    }

    @Test
    void flagsAnExemptionThatIsGoneOrHasNoCheckpoint() {
        var gone = COMPOSER + "RetiredSender";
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
                        shortcut + " -> LineNoteWriter.postPackage");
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
     * The classes that read each guarded action kind, by kind. A nested class counts as the listed class that encloses
     * it, so the result equals the owners exactly when no other class names a kind and every owner still does.
     */
    static Map<String, Set<String>> actionReaders(JavaClasses scope, Map<String, Set<String>> owners) {
        // A classic switch on the enum reads a synthetic map class, whose initializer reads the constants of its cases.
        // ArchUnit drops the read of the map. A switch with a null case or a pattern names its cases only as arguments
        // of an invokedynamic bootstrap, which ArchUnit does not show. So the class file tells which kinds a class
        // switches on.
        var mapKinds = new HashMap<String, Set<String>>();
        for (var type : scope) {
            if (type.getModifiers().contains(JavaModifier.SYNTHETIC)) mapKinds.put(type.getName(), kindsRead(type));
        }
        var readers = new TreeMap<String, Set<String>>();
        for (var type : scope) {
            if (type.getName().equals(ACTION_KIND) || type.getModifiers().contains(JavaModifier.SYNTHETIC)) continue;
            var kinds = new TreeSet<>(kindsRead(type));
            kinds.addAll(switchKinds(type, mapKinds));
            for (var kind : kinds) {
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

    private static Set<String> kindsRead(JavaClass type) {
        var kinds = new TreeSet<String>();
        for (var access : type.getFieldAccessesFromSelf()) {
            if (access.getTargetOwner().getName().equals(ACTION_KIND)) kinds.add(access.getName());
        }
        return kinds;
    }

    /** The kinds that the class's switches name: through a synthetic map class, or as labels of a switch bootstrap. */
    private static Set<String> switchKinds(JavaClass type, Map<String, Set<String>> mapKinds) {
        var kind = ClassDesc.of(ACTION_KIND);
        var switchMap = "$SwitchMap$" + ACTION_KIND.replace('.', '$');
        var kinds = new TreeSet<String>();
        for (var method : ClassFile.of().parse(classBytes(type)).methods()) {
            for (var element : method.code().map(CodeModel::elementList).orElse(List.of())) {
                if (element instanceof FieldInstruction field && field.name().equalsString(switchMap))
                    kinds.addAll(
                            mapKinds.getOrDefault(field.owner().asInternalName().replace('/', '.'), Set.of()));
                if (element instanceof InvokeDynamicInstruction indy
                        && indy.bootstrapMethod().owner().equals(SWITCH_BOOTSTRAPS)) {
                    boolean onKind =
                            indy.typeSymbol().parameterList().getFirst().equals(kind);
                    for (var label : indy.bootstrapArgs()) {
                        if (onKind && label instanceof String name) kinds.add(name);
                        enumLabel(label).ifPresent(kinds::add);
                    }
                }
            }
        }
        return kinds;
    }

    /**
     * The constant of an action-kind label of a pattern switch, which javac writes as
     * {@code EnumDesc.of(ClassDesc.of(enum), constant)}.
     */
    private static Optional<String> enumLabel(ConstantDesc label) {
        if (label instanceof Enum.EnumDesc<?> desc)
            return desc.constantType().equals(ClassDesc.of(ACTION_KIND))
                    ? Optional.of(desc.constantName())
                    : Optional.empty();
        if (!(label instanceof DynamicConstantDesc<?> desc) || desc.bootstrapArgs().length != 3)
            return Optional.empty();
        var args = desc.bootstrapArgs();
        return args[1] instanceof DynamicConstantDesc<?> type
                        && Arrays.asList(type.bootstrapArgs()).contains(ACTION_KIND)
                        && args[2] instanceof String constant
                ? Optional.of(constant)
                : Optional.empty();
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
                        .anyMatch(prefix -> ((origin.getPackageName() + ".").startsWith(prefix)
                                && (!prefix.equals(MENTOR)
                                        || (!(origin.getPackageName() + ".").startsWith(MENTOR + "agent.")
                                                && !(origin.getPackageName() + ".").startsWith(MENTOR + "conversation.")
                                                && !(origin.getPackageName() + ".").startsWith(MENTOR + "integration.")
                                                && !(origin.getPackageName() + ".").startsWith(MENTOR + "practices.")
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
                MentorDoorFromOutside.class,
                LegacyRelay.class,
                WorkPlaceShortcut.class,
                IssueLikeSurface.class,
                FixtureWriter.class,
                SendsThroughAnImplementation.class,
                PassesAMethodReference.class,
                FindingsToSlack.class,
                QueuesASlackNotice.class,
                StatusTextWithinItsDoor.class,
                StatusTextBeyondItsDoor.class,
                SwitchesToQueueANotice.class,
                SwitchesWithANullCase.class,
                MatchesANoticePattern.class,
                IssueLikeSurfaceInAField.class,
                IssueLikeSurfaceFromAHolder.class,
                SummaryBase.class,
                InheritsASummary.class,
                SummaryByDefault.class,
                DefaultsToASummary.class));
        for (int number = 1; ; number++) {
            try {
                var type = Class.forName(WorkPlaceComposerBoundaryArchTest.class.getName() + "$" + number);
                if (type.isSynthetic()) fixtures.add(type);
            } catch (ClassNotFoundException ignored) {
                return fixtures;
            }
        }
    }

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    abstract static class FixtureWriter implements SummaryWriter {}

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class SendsThroughAnImplementation {
        CopyUpdateReceipt update(
                FixtureWriter writer, FeedbackTarget target, SummaryHandle existing, SummaryContent content) {
            return writer.updateSummary(target, existing, content);
        }
    }

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class PassesAMethodReference {
        BiConsumer<Long, UUID> deliverLater(TeamFeedbackPort port) {
            return port::delivered;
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

    /** Sends fixed text through its door, and also appends to a conversation, which its entry does not name. */
    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class StatusTextBeyondItsDoor {
        void notice(SlackNoticeActions notices, ConversationEntryService entries, ConversationEntryDraft draft) {
            notices.reply(1L, "team", "learner", null, new SlackNotice("direct", null, "1", "fixed text", false));
            entries.append(1L, UUID.randomUUID(), draft);
        }
    }

    /** Names {@code SLACK_NOTICE} only in a switch, which reads the constant through a synthetic map class. */
    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class SwitchesToQueueANotice {
        boolean queues(ActionKind kind) {
            return switch (kind) {
                case SLACK_NOTICE -> true;
                default -> false;
            };
        }
    }

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class QueuesASlackNotice {
        ActionKind kind() {
            return ActionKind.SLACK_NOTICE;
        }
    }

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class UnlistedSender {
        PreparedPackage send(FeedbackStore store) {
            return store.prepareAll(1L, UUID.randomUUID(), List.of(), null);
        }
    }

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class MentorDoorFromOutside {
        PreparedPackage submit(OnWorkFeedback mentorDoor) {
            return mentorDoor.submit(1L, UUID.randomUUID(), List.of());
        }
    }

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class LegacyRelay {
        public PreparedPackage publish(FeedbackStore store) {
            return apply(store);
        }

        public PreparedPackage publishLater(FeedbackStore store) {
            Supplier<PreparedPackage> later = () -> apply(store);
            return later.get();
        }

        private PreparedPackage apply(FeedbackStore store) {
            return store.prepareAll(1L, UUID.randomUUID(), List.of(), null);
        }
    }

    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class WorkPlaceShortcut {
        PreparedPackage throughTheLegacyComposer(LegacyRelay relay, FeedbackStore store) {
            return relay.publish(store);
        }

        PreparedPackage laterThroughTheLegacyComposer(LegacyRelay relay, FeedbackStore store) {
            return relay.publishLater(store);
        }

        CopyWriteResult onTheWork(
                LineNoteWriter writer, FeedbackTarget target, OnWorkPackage publication, CopyWriteFence fence) {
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

    /** Names {@code SLACK_NOTICE} only in a switch with a null case, which javac writes as a bootstrap label. */
    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class SwitchesWithANullCase {
        boolean queues(@Nullable ActionKind kind) {
            return switch (kind) {
                case SLACK_NOTICE -> true;
                case null, default -> false;
            };
        }
    }

    /** Names {@code SLACK_NOTICE} only as a qualified constant of a pattern switch. */
    @SuppressWarnings({"unused", "UnusedMethod"}) // Read by ArchUnit only.
    static final class MatchesANoticePattern {
        boolean queues(Object kind) {
            return switch (kind) {
                case ActionKind.SLACK_NOTICE -> true;
                default -> false;
            };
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
