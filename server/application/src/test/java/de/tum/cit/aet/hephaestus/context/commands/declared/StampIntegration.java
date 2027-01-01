package de.tum.cit.aet.hephaestus.context.commands.declared;

import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Asked;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Change;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Default;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Input;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.On;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Proof;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Whose;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionReceipts.Receipt;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.integrations.quillroom.QuillroomConnection;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.WorkDoor;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.context.annotation.Bean;
import org.springframework.test.util.AopTestUtils;

/**
 * A test integration whose two actions no other code names: it puts a stamp on a widget, and it takes its own stamp
 * off. Only this class declares them. The setting, the offer, the outbox, the receipt and the lookup learn them from
 * the declaration.
 *
 * <p>The tool is one that only the tests have. {@link QuillroomConnection} declares how a workspace connects it. All
 * integration tests share this tool, so a test resets what it told the tool to answer.
 */
@TestComponent
public class StampIntegration {
    public static final IntegrationKind TOOL = QuillroomConnection.KIND;
    public static final ActionName STAMP = new ActionName("STAMP_WIDGET");
    public static final ActionName UNSTAMP = new ActionName("UNSTAMP_WIDGET");
    public static final String WIDGET = "fixture.widget";

    /** The tool: the stamps that it holds by the key in their text, and how it answers the next call. */
    public static final class StampTool {
        public final Map<String, String> stamps = new ConcurrentHashMap<>();
        public final AtomicInteger writes = new AtomicInteger();
        /** The signed record that came with the text of each write. */
        public final List<String> records = new CopyOnWriteArrayList<>();
        /** The next write arrives, and its answer does not. */
        public volatile boolean losesAnswer;

        /** The writes prepare their text first, and ask right before they publish it. */
        volatile boolean prepares;

        /** What the next writes answer without a stamp. */
        volatile ActionPerformer.@Nullable Performed answers;

        volatile @Nullable String refuses;
        volatile @Nullable String forbids;
        /** Runs while the tool is asked, between the claim of an action and the start of its write. */
        volatile Runnable whenAsked = () -> {};
        /** Runs when the tool has the text, before it answers. */
        public volatile Runnable whenWritten = () -> {};

        /** The tool allows no action for this reason; null allows them again. */
        public void forbid(@Nullable String reason) {
            forbids = reason;
        }

        public void reset() {
            stamps.clear();
            writes.set(0);
            records.clear();
            losesAnswer = false;
            prepares = false;
            answers = null;
            refuses = null;
            forbids = null;
            whenAsked = () -> {};
            whenWritten = () -> {};
        }
    }

    /** The receipts that the owner of the sessions got. */
    static final class Receipts implements ActionReceipts {
        final List<Receipt> ended = new CopyOnWriteArrayList<>();
        /** The next end does not commit, as when the server dies before it. */
        volatile boolean losesNext;

        @Override
        public void ended(Receipt receipt) {
            if (losesNext) {
                losesNext = false;
                throw new IllegalStateException("The end is lost");
            }
            ended.add(receipt);
        }
    }

    /** The owner of the sessions, who can stop an action until its write starts. */
    static final class Gate implements ActionGate {
        final Set<String> stopped = ConcurrentHashMap.newKeySet();
        final AtomicInteger asked = new AtomicInteger();
        /** The next question gets no answer, as while the workspace changes. */
        volatile boolean undecided;

        @Override
        public boolean mayStart(long workspaceId, String key) {
            asked.incrementAndGet();
            if (undecided) {
                undecided = false;
                throw new IllegalStateException("The workspace is changing now");
            }
            return !stopped.contains(key);
        }
    }

    /** Lets the owner of the sessions agree to every key. The real one refuses a key without a saved send. */
    public static void agree(WorkDoor sessions) {
        doReturn(true)
                .when(AopTestUtils.<WorkDoor>getUltimateTargetObject(sessions))
                .mayStart(anyLong(), anyString());
    }

    /** A connection of the workspace to the tool. */
    public static Connection connection(long workspace) {
        var connection = new Connection(
                workspace, TOOL, new QuillroomConnection.Settings(QuillroomConnection.SERVER, "team-" + workspace));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        return connection;
    }

    @Bean
    static Gate stampGate() {
        return new Gate();
    }

    @Bean
    static StampTool stampTool() {
        return new StampTool();
    }

    @Bean
    static Receipts stampReceipts() {
        return new Receipts();
    }

    @Bean
    static ToolActions stampActions(StampTool tool) {
        return actions(tool);
    }

    static ToolActions actions(StampTool tool) {
        List<ActionDeclaration> declared = List.of(
                new ActionDeclaration(
                        STAMP,
                        "Stamp",
                        "Puts a stamp with a text on the widget.",
                        new On(Set.of(WIDGET), "stamp", Whose.ANY),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.ON, new Stamp(tool)),
                        List.of(Input.text("text", "The text of the stamp.")),
                        Set.of("stamps: write"),
                        Change.of(null, UNSTAMP.value()),
                        new Proof.Marker(),
                        null,
                        Set.of(),
                        "A stamp on the widget"),
                new ActionDeclaration(
                        UNSTAMP,
                        "Remove stamp",
                        "Takes a stamp of Hephaestus off the widget.",
                        new On(Set.of(WIDGET), "stamp", Whose.OWN),
                        Set.of(Account.APP),
                        new Asked.BySession(Default.OFF, new Unstamp(tool)),
                        List.of(Input.own("stamp", "The stamp to take off.")),
                        Set.of("stamps: write"),
                        Change.NONE,
                        new Proof.State(true),
                        null,
                        Set.of(),
                        "The stamp is gone"));
        return new ToolActions() {
            @Override
            public IntegrationKind tool() {
                return TOOL;
            }

            @Override
            public List<ActionDeclaration> actions() {
                return declared;
            }
        };
    }

    private static ActionPerformer.Allowed allowed(StampTool tool) {
        tool.whenAsked.run();
        String forbids = tool.forbids;
        return forbids == null ? ActionPerformer.Allowed.YES : new ActionPerformer.Allowed.No(forbids);
    }

    private record Stamp(StampTool tool) implements ActionPerformer {
        @Override
        public ActionPerformer.Allowed allowed(Target target, Account as) {
            return StampIntegration.allowed(tool);
        }

        @Override
        public Performed perform(Call call, BooleanSupplier mayPublish) {
            return tool.prepares && !mayPublish.getAsBoolean()
                    ? new Performed.NotNow(Duration.ofMinutes(1))
                    : perform(call);
        }

        @Override
        public Performed perform(Call call) {
            Performed answers = tool.answers;
            if (answers != null) return answers;
            String refuses = tool.refuses;
            if (refuses != null) return new Performed.Refused(refuses);
            String id = "stamp-" + tool.writes.incrementAndGet();
            tool.stamps.put(call.key(), id);
            tool.records.add(Objects.requireNonNull(call.record("text")));
            tool.whenWritten.run();
            if (tool.losesAnswer) {
                tool.losesAnswer = false;
                return new Performed.Unknown();
            }
            return new Performed.Done(id);
        }

        @Override
        public Found find(Call call) {
            String id = tool.stamps.get(call.key());
            return id == null ? new Found.Absent() : new Found.Present(id);
        }
    }

    private record Unstamp(StampTool tool) implements ActionPerformer {
        @Override
        public ActionPerformer.Allowed allowed(Target target, Account as) {
            return StampIntegration.allowed(tool);
        }

        @Override
        public Performed perform(Call call) {
            tool.stamps.values().remove(call.input("stamp"));
            return new Performed.Done(call.input("stamp"));
        }

        /** The action is there when the stamp is gone. */
        @Override
        public Found find(Call call) {
            return tool.stamps.containsValue(call.input("stamp"))
                    ? new Found.Absent()
                    : new Found.Present(call.input("stamp"));
        }
    }
}
