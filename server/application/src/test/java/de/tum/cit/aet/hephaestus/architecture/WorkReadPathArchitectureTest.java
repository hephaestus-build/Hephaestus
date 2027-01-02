package de.tum.cit.aet.hephaestus.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartReads;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.springframework.web.bind.annotation.RestController;

/**
 * Work is read by find, open, search, follow and history. A session, a run of a Workflow and an MCP tool have no
 * reader of their own: they ask {@code context.evidence}, which binds one. So the first test names each class that
 * holds a bound reader, and a new one must be added here with its reason.
 *
 * <p>The pages of the app still read the tables of their tool with their own queries. The second test names each
 * controller of {@code context} outside its connections and its actions, so that a new page is a decision and not an
 * accident.
 */
class WorkReadPathArchitectureTest extends HephaestusArchitectureTest {
    private static final String BASE = "de.tum.cit.aet.hephaestus.";

    private static final Set<String> READERS = Set.of(
            ItemParts.Authorized.class.getName(),
            PartReads.class.getName(),
            BASE + "context.connections.connection.ItemReaders",
            BASE + "context.entities.items.contract.ItemReaders");

    private static String outermost(JavaClass type) {
        String name = type.getName();
        int nested = name.indexOf('$');
        return nested < 0 ? name : name.substring(0, nested);
    }

    @Test
    void shouldLetOnlyTheNamedClassesHoldABoundReader() {
        var holders = classes.stream()
                .filter(type -> type.getDirectDependenciesFromSelf().stream()
                        .anyMatch(to -> READERS.contains(to.getTargetClass().getName())))
                .map(WorkReadPathArchitectureTest::outermost)
                .filter(name -> !READERS.contains(name) && !name.equals(ItemParts.class.getName()))
                .collect(Collectors.toSet());

        assertThat(holders)
                .containsExactlyInAnyOrder(
                        // The framework that binds a reader to one connection and one purpose.
                        BASE + "context.access.ConnectionReaders",
                        BASE + "context.entities.items.scm.workspace.adapter.ItemReadersAdapter",
                        // The five reads, for a session, a run and a saved case.
                        BASE + "context.evidence.WorkReads",
                        BASE + "context.evidence.WorkTools",
                        BASE + "context.evidence.WorkDeclarations",
                        BASE + "context.evidence.AdmittedSourceOperations",
                        BASE + "context.evidence.pin.ItemEvidence",
                        BASE + "context.evidence.pin.CaseParts",
                        BASE + "context.evidence.pin.ChangedFiles",
                        BASE + "context.evidence.pin.ChangeInventory",
                        // The index of the words and the relations of an item, written when its text is stored.
                        BASE + "context.entities.items.ItemText",
                        BASE + "context.entities.relations.ItemRelations",
                        BASE + "context.integrations.outline.sync.webhooks.OutlineObservations",
                        // The names of items that a model may see.
                        BASE + "context.entities.items.registry.RegisteredItemLabels",
                        BASE + "context.entities.items.registry.StoredWorkReads",
                        BASE + "context.entities.items.spi.ModelItemLabels",
                        // A link to work, resolved for its reader.
                        BASE + "context.queries.WorkLinksController",
                        // The page of a Figma file and the capture of a file for a Review.
                        BASE + "context.integrations.figma.entities.items.FigmaFileController",
                        BASE + "context.integrations.figma.entities.items.FigmaFileReader",
                        BASE + "context.integrations.figma.entities.items.FigmaFileSource",
                        BASE + "context.integrations.figma.entities.items.FigmaReferences",
                        // Finds the item that a Review is about.
                        BASE + "reviews.review.ProductItemQuery",
                        // Names the work that two people have in common.
                        BASE + "mentoring.conversations.together.Together");
    }

    @Test
    void shouldNameEachControllerThatCanShowWork() {
        var controllers = classes.stream()
                .filter(type -> type.getPackageName().startsWith(BASE + "context"))
                .filter(type -> !type.getPackageName().contains(".connections")
                        && !type.getPackageName().startsWith(BASE + "context.actions"))
                .filter(type ->
                        type.isAnnotatedWith(RestController.class) || type.isMetaAnnotatedWith(RestController.class))
                .map(JavaClass::getName)
                .collect(Collectors.toSet());

        assertThat(controllers)
                .containsExactlyInAnyOrder(
                        // Read through a bound reader: open, versions and the resolution of a link.
                        BASE + "context.integrations.figma.entities.items.FigmaFileController",
                        BASE + "context.queries.WorkLinksController",
                        // Pages that read the tables of their tool with their own queries, not through a bound
                        // reader. The integration of the tool owns each of them.
                        BASE + "context.queries.activity.overview.WorkItemController",
                        BASE + "context.integrations.github.entities.items.GitHubWorkController",
                        BASE + "context.integrations.gitlab.entities.items.GitLabWorkController",
                        BASE + "context.integrations.outline.entities.items.item.OutlineDocumentController",
                        BASE + "context.integrations.slack.queries.item.SlackThreadController",
                        // A board or a selection that a member sends, and what Hephaestus admitted of it.
                        BASE + "context.integrations.figma.entities.items.FigJamBoardController",
                        BASE + "context.integrations.figma.entities.items.FigmaSelectionController",
                        BASE + "context.evidence.host.HostCaptureController",
                        BASE + "context.evidence.host.HostCaptureDeletionController",
                        BASE + "context.queries.AdmittedWorkController",
                        // Setup: what a connection follows, its people and its sync. No content of work.
                        BASE + "context.integrations.github.entities.items.monitoring.ConnectionRepositoryController",
                        BASE + "context.integrations.gitlab.entities.items.monitoring.ConnectionProjectController",
                        BASE + "context.integrations.outline.entities.items.collection.ConnectionCollectionController",
                        BASE + "context.integrations.github.queries.people.GitHubPeopleController",
                        BASE + "context.integrations.gitlab.queries.people.GitLabPeopleController",
                        BASE + "context.integrations.outline.queries.people.OutlinePeopleController",
                        BASE + "context.integrations.slack.queries.item.SlackChannelController",
                        BASE + "context.integrations.slack.access.channel.ConnectionChannelController",
                        BASE + "context.integrations.slack.actions.channel.ConnectionReadersNoticeController",
                        BASE + "context.queries.people.PeopleController",
                        BASE + "context.queries.people.ToolsController",
                        BASE + "context.sync.api.SyncController",
                        BASE + "context.sync.inbox.FailedEventController",
                        BASE + "context.sync.webhook.WebhookController",
                        BASE + "context.queries.workspace.WorkspaceSetupController",
                        // What a person allows Hephaestus to do with their Slack messages. No content of work.
                        BASE + "context.integrations.slack.access.preferences.ConnectionOptOutController",
                        BASE + "context.integrations.slack.access.preferences.SlackDirectMessageController",
                        BASE + "context.integrations.slack.access.preferences.SlackUserPreferencesUserController",
                        BASE + "context.integrations.slack.access.preferences.WorkspaceSlackPreferencesController");
    }
}
