package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DeliveryId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.PullRequestItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ProviderOccasion;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceFeatures;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceSettingsService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.MemberLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewTriggers;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

@Tag("unit")
class ConnectionReviewsTest {
    private final ConnectionRepository rows = mock();
    private final WorkspaceLocks workspaces = mock();
    private final MemberLocks members = mock();
    private final AuditLog audit = mock();
    private final WorkspaceFeatures features = new WorkspaceFeatures();
    private final WorkspaceRepository work = mock();
    private final Integration<?, ?, ?, ?> provider = mock();
    private final ConnectionPermissions permissions =
            new ConnectionPermissions(workspaces, members, rows, audit, List.of(provider));
    private final ConnectionReviews reviews =
            new ConnectionReviews(permissions, new WorkspaceSettingsService(work, mock()));
    private final Connection connection = spy(new Connection());

    ConnectionReviewsTest() {
        doReturn(IntegrationKind.GITHUB).when(connection).getKind();
        when(provider.provider()).thenReturn("github");
        var actions = List.<Integration.Act<?>>of(
                action(Operation.COMMENT),
                action(Operation.REPLY),
                action(Operation.REACT),
                action(Operation.EDIT),
                action(Operation.RESOLVE),
                action(Operation.REOPEN),
                action(Operation.DIRECT_MESSAGE));
        when(provider.actions()).thenReturn(actions);
        doReturn(ConnectionState.ACTIVE).when(connection).getState();
        when(workspaces.lockActive(1)).thenReturn(Optional.of(mock()));
        var workspace = mock(Workspace.class);
        when(workspace.getFeatures()).thenReturn(features);
        when(work.findByIdForUpdate(1L)).thenReturn(Optional.of(workspace));
        when(rows.lockForSettings(1, 2)).thenReturn(Optional.of(connection));
        when(rows.findByIdAndWorkspaceId(2L, 1)).thenReturn(Optional.of(connection));
    }

    private static Integration.Act<?> action(Operation operation) {
        Integration.Act<?> action = mock();
        when(action.operation()).thenReturn(operation);
        return action;
    }

    @Test
    void commentsUseOnlySupportedOperationsAndTurningOffClearsOldGrants() {
        when(members.holdAdmin(1, 3)).thenReturn(true);
        var actions = List.<Integration.Act<?>>of(
                action(Operation.COMMENT),
                action(Operation.REPLY),
                action(Operation.REACT),
                action(Operation.DIRECT_MESSAGE));
        when(provider.actions()).thenReturn(actions);
        reviews.choose(1, 2, 3, true);
        assertThat(connection.getAllowedActions())
                .containsExactlyInAnyOrder(Operation.COMMENT, Operation.REPLY, Operation.REACT);
        assertThat(reviews.enabled(1, 2)).isTrue();
        connection.allowActions(Set.of(Operation.REACT, Operation.EDIT));
        assertThat(reviews.enabled(1, 2)).isFalse();
        reviews.choose(1, 2, 3, false);
        assertThat(connection.getAllowedActions()).isEmpty();
    }

    @Test
    void anIntegrationWithoutCommentActionsCannotGrantThem() {
        when(members.holdAdmin(1, 3)).thenReturn(true);
        when(provider.actions()).thenReturn(List.of());
        connection.allowActions(Set.of(Operation.COMMENT));
        assertThat(reviews.enabled(1, 2)).isFalse();
        assertThatThrownBy(() -> reviews.choose(1, 2, 3, true)).isInstanceOf(AccessForbiddenException.class);
        verifyNoInteractions(audit);
        reviews.choose(1, 2, 3, false);
        assertThat(connection.getAllowedActions()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void eitherAnswerEnablesTheOpenedPullRequestTrigger(boolean comment) {
        when(members.holdAdmin(1, 3)).thenReturn(true);
        var queries = mock(WorkspaceQueries.class);
        when(queries.findById(1))
                .thenAnswer(call -> Optional.of(new WorkspaceQueries.ReviewWorkspace(
                        mock(),
                        true,
                        new WorkspaceQueries.ReviewFeatures(
                                features.getPracticesEnabled(),
                                features.getPracticeReviewEventEnabled(),
                                features.getPracticeReviewRequestEnabled(),
                                features.getBoardReviewsEnabled()))));
        var change = new PullRequestItemDescriptor();
        var items = mock(ItemIndexService.class);
        var triggers = new ReviewTriggers(queries, new ItemDescriptorRegistry(List.of(change)), items);
        var event = new Observation.Observed(
                new Observation.Cause(new Receiver(1, 2), Optional.empty(), "inbox:1", Instant.EPOCH),
                Optional.of(new DeliveryId("1")),
                new Observation(
                        Observation.Kind.OPENED,
                        "11",
                        "open",
                        Optional.of(new ProviderVersion("head")),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        Observation.Actor.PERSON,
                        Optional.of("writer"),
                        Optional.empty(),
                        Observation.Address.SHARED));
        assertThat(triggers.enabled(event, change.kind())).isFalse();
        reviews.choose(1, 2, 3, comment);
        assertThat(reviews.enabled(1, 2)).isEqualTo(comment);
        assertThat(triggers.enabled(event, change.kind())).isTrue();
        triggers.record(event, 11, change.kind());
        verify(items).recordObservation(any(), any(ProviderOccasion.class));
        reviews.choose(1, 2, 3, !comment);
        assertThat(features.getPracticesEnabled()).isTrue();
        assertThat(reviews.enabled(1, 2)).isEqualTo(!comment);
    }

    @Test
    void shouldAllowExactlyTheChosenActionsAndRecordEachChangeOnce() {
        when(members.holdAdmin(1, 3)).thenReturn(true);
        assertThat(permissions.list(1, 2))
                .containsOnlyKeys(
                        Operation.COMMENT,
                        Operation.REPLY,
                        Operation.REACT,
                        Operation.EDIT,
                        Operation.RESOLVE,
                        Operation.REOPEN)
                .doesNotContainValue(true);
        permissions.choose(1, 2, 3, Set.of(Operation.REPLY));
        permissions.choose(1, 2, 3, Set.of(Operation.REPLY));
        assertThat(permissions.list(1, 2)).containsEntry(Operation.REPLY, true).containsEntry(Operation.COMMENT, false);
        assertThat(reviews.enabled(1, 2)).isTrue();
        permissions.choose(1, 2, 3, Set.of());
        assertThat(permissions.list(1, 2)).doesNotContainValue(true);
        verify(audit, times(2)).record(any(ConfigAuditEntry.class));
    }

    @Test
    void shouldRefuseAnActionThatTheToolDoesNotDeclareOrThatAPersonDecides() {
        when(members.holdAdmin(1, 3)).thenReturn(true);
        for (var action : List.of(Operation.ANNOUNCE, Operation.DIRECT_MESSAGE))
            assertThatThrownBy(() -> permissions.choose(1, 2, 3, Set.of(Operation.REPLY, action)))
                    .isInstanceOf(InvalidInputException.class);
        assertThat(connection.getAllowedActions()).isEmpty();
        verifyNoInteractions(audit);
    }

    @Test
    void losingTheRoleOrCrossingWorkspacesChangesNothing() {
        assertThatThrownBy(() -> reviews.choose(1, 2, 3, true)).isInstanceOf(AccessForbiddenException.class);
        assertThatThrownBy(() -> reviews.choose(2, 2, 3, true)).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> permissions.choose(1, 2, 3, Set.of(Operation.REPLY)))
                .isInstanceOf(AccessForbiddenException.class);
        assertThatThrownBy(() -> permissions.list(2, 2)).isInstanceOf(EntityNotFoundException.class);
        assertThatThrownBy(() -> reviews.enabled(2, 2)).isInstanceOf(EntityNotFoundException.class);
        assertThat(connection.getAllowedActions()).isEmpty();
        verifyNoInteractions(audit);
    }
}
