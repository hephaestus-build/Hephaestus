package de.tum.cit.aet.hephaestus.context.commands.declared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionKind;
import de.tum.cit.aet.hephaestus.context.commands.action.RestoreTreatment;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Asked;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Change;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Default;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Input;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.On;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Proof;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Whose;
import de.tum.cit.aet.hephaestus.context.commands.declared.StampIntegration.StampTool;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class DeclaredActionCatalogTest {
    private static final ActionPerformer PERFORMER = new ActionPerformer() {
        @Override
        public Allowed allowed(Target target, Account as) {
            return Allowed.YES;
        }

        @Override
        public Performed perform(Call call) {
            return new Performed.Done("1");
        }

        @Override
        public Found find(Call call) {
            return new Found.Absent();
        }
    };

    @Test
    void shouldGiveEachPerformedNameTheOutboxKindOfItsProof() {
        var catalog = catalog(
                Set.of(),
                tool(
                        StampIntegration.TOOL,
                        proposed("WITH_MARKER", new Proof.Marker(), Change.NONE),
                        proposed("WITH_STATE", new Proof.State(true), Change.NONE),
                        proposed("WITHOUT_LOOKUP", new Proof.None(), Change.NONE)));

        assertThat(catalog.kinds().keySet())
                .extracting(ActionName::value)
                .containsExactlyInAnyOrder("WITH_MARKER", "WITH_STATE", "WITHOUT_LOOKUP");
        assertThat(kind(catalog, "WITH_MARKER").name()).isEqualTo("WITH_MARKER");
        assertThat(kind(catalog, "WITH_MARKER").restoreTreatment()).isEqualTo(RestoreTreatment.CHECK);
        assertThat(kind(catalog, "WITH_MARKER").atMostOnce()).isFalse();
        assertThat(kind(catalog, "WITHOUT_LOOKUP").atMostOnce()).isTrue();
        assertThat(kind(catalog, "WITHOUT_LOOKUP").restoreTreatment()).isEqualTo(RestoreTreatment.SUPPRESS);
        assertThat(kind(catalog, "WITH_STATE").sameAbsence(kind(catalog, "WITH_MARKER")))
                .as("only a state that a complete read does not find proves that nothing was written")
                .isFalse();
    }

    @Test
    void shouldFindADeclarationByItsStoredNamesAndNothingForARetiredName() {
        var catalog = catalog(Set.of(), StampIntegration.actions(new StampTool()));

        assertThat(catalog.find("QUILLROOM", "STAMP_WIDGET")).isPresent();
        assertThat(catalog.find("QUILLROOM", "RETIRED_ACTION")).isEmpty();
        assertThat(catalog.find("GITHUB", "STAMP_WIDGET")).isEmpty();
    }

    @Test
    void shouldLetTwoToolsDeclareOneName() {
        var catalog = catalog(
                Set.of(),
                tool(IntegrationKind.GITHUB, proposed("REPLY", new Proof.Marker(), Change.NONE)),
                tool(IntegrationKind.GITLAB, proposed("REPLY", new Proof.Marker(), Change.NONE)));

        assertThat(catalog.all()).hasSize(2);
        assertThat(catalog.kinds()).hasSize(1);
    }

    @Test
    void shouldRefuseToStartWhenTwoToolsProveOneNameInDifferentWays() {
        assertThatThrownBy(() -> catalog(
                        Set.of(),
                        tool(IntegrationKind.GITHUB, proposed("REACT", new Proof.State(true), Change.NONE)),
                        tool(IntegrationKind.GITLAB, proposed("REACT", new Proof.None(), Change.NONE))))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("REACT")
                .hasMessageContaining("Choose another name");
    }

    @Test
    void shouldRefuseToStartWhenAToolDeclaresANameTwice() {
        assertThatThrownBy(() -> catalog(
                        Set.of(),
                        tool(
                                StampIntegration.TOOL,
                                proposed("STAMP", new Proof.Marker(), Change.NONE),
                                proposed("STAMP", new Proof.Marker(), Change.NONE))))
                .hasMessageContaining("QUILLROOM declares STAMP twice");
    }

    @Test
    void shouldRefuseToStartWhenTwoBeansDeclareOneTool() {
        assertThatThrownBy(() -> catalog(
                        Set.of(),
                        tool(StampIntegration.TOOL, proposed("STAMP", new Proof.Marker(), Change.NONE)),
                        tool(StampIntegration.TOOL, proposed("PAINT", new Proof.Marker(), Change.NONE))))
                .hasMessageContaining("Two beans declare the actions of QUILLROOM");
    }

    @Test
    void shouldRefuseToStartWhenARemovalIsNotDeclaredByTheSameTool() {
        assertThatThrownBy(() -> catalog(
                        Set.of(),
                        tool(IntegrationKind.GITHUB, proposed("POST", new Proof.Marker(), Change.of(null, "REMOVE"))),
                        tool(IntegrationKind.GITLAB, proposed("REMOVE", new Proof.State(true), Change.NONE))))
                .hasMessageContaining("POST of GITHUB names REMOVE, which GITHUB does not declare");
    }

    @Test
    void shouldRefuseToStartWhenAnOutboxAdapterOfItsOwnAlreadyCarriesAProposedName() {
        assertThatThrownBy(() -> catalog(
                        Set.of(new ActionName("EMAIL")),
                        tool(StampIntegration.TOOL, proposed("EMAIL", new Proof.None(), Change.NONE))))
                .hasMessageContaining("EMAIL of QUILLROOM has a performer");
    }

    @Test
    void shouldRequireAnOutboxAdapterForAnActionOfTheServerOnlyWhereTheToolIsOn() {
        var declaration = byServer("WORK_COMMENT");
        var catalog = new DeclaredActionCatalog(List.of(tool(IntegrationKind.GITHUB, declaration)));

        assertThatThrownBy(() -> catalog.requireAdapters(Set.of(), tool -> true))
                .hasMessageContaining("No outbox adapter carries out WORK_COMMENT of GITHUB");
        assertThatCode(() -> catalog.requireAdapters(Set.of(), tool -> false)).doesNotThrowAnyException();
        assertThatCode(() -> catalog.requireAdapters(Set.of(new ActionName("WORK_COMMENT")), tool -> true))
                .doesNotThrowAnyException();
        assertThat(catalog.kinds())
                .as("the server's own adapter carries the name, not the adapter of the declared actions")
                .isEmpty();
    }

    @Test
    void shouldRefuseToStartWhenAnActionAddressesTwoEarlierActions() {
        var declaration = new ActionDeclaration(
                new ActionName("MERGE_STAMPS"),
                "Merge",
                "Merges two stamps.",
                new On(Set.of(StampIntegration.WIDGET), "stamp", Whose.OWN),
                Set.of(Account.APP),
                new Asked.BySession(Default.OFF, PERFORMER),
                List.of(Input.own("one", "The first stamp."), Input.own("other", "The second stamp.")),
                Set.of(),
                Change.NONE,
                new Proof.State(true),
                null,
                Set.of(),
                "One stamp");

        assertThatThrownBy(() -> catalog(Set.of(), tool(StampIntegration.TOOL, declaration)))
                .hasMessageContaining("MERGE_STAMPS of QUILLROOM addresses more than one earlier action");
    }

    private static ActionKind kind(DeclaredActionCatalog catalog, String name) {
        return Objects.requireNonNull(catalog.kinds().get(new ActionName(name)));
    }

    private static DeclaredActionCatalog catalog(Set<ActionName> carried, ToolActions... tools) {
        var catalog = new DeclaredActionCatalog(List.of(tools));
        catalog.requireAdapters(carried, tool -> true);
        return catalog;
    }

    private static ActionDeclaration proposed(String name, Proof proof, Change change) {
        return new ActionDeclaration(
                new ActionName(name),
                name,
                "Does " + name + ".",
                new On(Set.of(StampIntegration.WIDGET), "stamp", Whose.ANY),
                Set.of(Account.APP),
                new Asked.BySession(Default.ON, PERFORMER),
                List.of(),
                Set.of(),
                change,
                proof,
                null,
                Set.of(),
                "Done");
    }

    private static ActionDeclaration byServer(String name) {
        return new ActionDeclaration(
                new ActionName(name),
                name,
                "Does " + name + ".",
                new On(Set.of(StampIntegration.WIDGET), "stamp", Whose.ANY),
                Set.of(Account.APP),
                new Asked.ByServer("a rule of the server"),
                List.of(),
                Set.of(),
                Change.NONE,
                new Proof.Marker(),
                null,
                Set.of(),
                "Done");
    }

    private static ToolActions tool(IntegrationKind kind, ActionDeclaration... declarations) {
        return new ToolActions() {
            @Override
            public IntegrationKind tool() {
                return kind;
            }

            @Override
            public List<ActionDeclaration> actions() {
                return List.of(declarations);
            }
        };
    }
}
