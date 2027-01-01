package de.tum.cit.aet.hephaestus.context.commands.declared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Asked;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Change;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Default;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.On;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Proof;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Whose;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionReceipts.Receipt;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** What the end of an action with several texts leaves on its row, on the row that it changes and in the receipt. */
class ToolActionStoreTest extends BaseUnitTest {
    private static final long WORKSPACE = 3;

    private final ToolActionRows rows = mock(ToolActionRows.class);
    private final List<Receipt> ended = new ArrayList<>();
    private final ToolAction comment = row("comment", "COMMENT", null);
    private ToolActionStore store;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        ObjectProvider<ActionReceipts> receipts = mock(ObjectProvider.class);
        lenient().when(receipts.stream()).thenAnswer(_ -> Stream.<ActionReceipts>of(ended::add));
        store = new ToolActionStore(
                rows, new DeclaredActionCatalog(List.of(new Tool())), receipts, mock(ObjectProvider.class));
        lenient().when(rows.lock(WORKSPACE, "comment")).thenReturn(Optional.of(comment));
    }

    @Test
    void shouldNameTheMissingPartsInTheReceipt() {
        store.end(WORKSPACE, "comment", ActionOutcome.CONFIRMED, "parts summary=1 n0= n1=3", "");

        assertThat(ended).singleElement().extracting(Receipt::missing).isEqualTo(List.of("n0"));
    }

    @Test
    void shouldKeepTheNativeIdThatTheOutboxCannotHold() {
        store.wrote(WORKSPACE, "comment", "parts summary=1 n0=2");
        store.end(WORKSPACE, "comment", ActionOutcome.CONFIRMED, null, "");

        assertThat(ended).singleElement().extracting(Receipt::nativeId).isEqualTo("parts summary=1 n0=2");
    }

    @Test
    void shouldCallACommentRemovedOnlyWhenNoPartIsLeft() {
        store.end(WORKSPACE, "comment", ActionOutcome.CONFIRMED, "parts summary=1 n0=2", "");

        remove("first", "parts n0=2");
        assertThat(comment.outcome).isEqualTo(ActionOutcome.CONFIRMED);
        assertThat(comment.nativeId).isEqualTo("parts summary=1");

        remove("second", "parts summary=1");
        assertThat(comment.outcome).isEqualTo(ActionOutcome.REMOVED);
    }

    private void remove(String key, String nativeId) {
        lenient().when(rows.lock(WORKSPACE, key)).thenReturn(Optional.of(row(key, "REMOVE_OWN", "comment")));
        store.end(WORKSPACE, key, ActionOutcome.CONFIRMED, nativeId, "");
    }

    private static ToolAction row(String key, String name, @Nullable String target) {
        return new ToolAction(WORKSPACE, key, "GITHUB", name, 7, "scm.pull_request", "77#42", target, Instant.EPOCH);
    }

    private static final class Tool implements ToolActions {
        @Override
        public IntegrationKind tool() {
            return IntegrationKind.GITHUB;
        }

        @Override
        public List<ActionDeclaration> actions() {
            return List.of(
                    action("COMMENT", Change.of(null, "REMOVE_OWN"), new Proof.Marker()),
                    action("REMOVE_OWN", Change.NONE, new Proof.State(true)));
        }

        private static ActionDeclaration action(String name, Change change, Proof proof) {
            return new ActionDeclaration(
                    new ActionName(name),
                    name,
                    name,
                    new On(Set.of("scm.pull_request"), "comment", Whose.ANY),
                    Set.of(Account.APP),
                    new Asked.BySession(Default.ON, mock(ActionPerformer.class)),
                    List.of(),
                    Set.of(),
                    change,
                    proof,
                    null,
                    Set.of(),
                    name);
        }
    }
}
