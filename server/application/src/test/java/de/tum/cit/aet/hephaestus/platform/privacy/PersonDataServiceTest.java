package de.tum.cit.aet.hephaestus.platform.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.AdministratorWorkspaceHold;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.LoggedEvents;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.mockito.Mock;
import org.mockito.Mockito;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

class PersonDataServiceTest extends BaseUnitTest {
    @Mock
    private JdbcTemplate jdbc;

    @Mock
    private PersonIdentityResolver resolver;

    @Mock
    private PersonDataRegistry registry;

    @Mock
    private PersonDataRequestRepository requests;

    @Mock
    private IdentityRestrictionService suppression;

    /** Whom the modules find for a person. It is apart from the registry of the stores, so a test sees who reads which. */
    @Mock
    private PersonDataRegistry modules;

    // Match application.yml when a frozen selection omits a zero erasedBefore count.
    private final JsonMapper mapper = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();

    @Mock
    private ErasureLocks locks;

    private PersonDataService service;

    @BeforeEach
    void createService() {
        Mockito.lenient()
                .when(modules.withSources(eq(DataOwner.Owner.REVIEWS), ArgumentMatchers.any()))
                .thenAnswer(call -> call.getArgument(1));
        service = new PersonDataService(
                new PersonDataScopeResolver(resolver, modules, mock(OwnerScope.class)),
                registry,
                requests,
                new PersonDataErasureHold(
                        suppression, locks, mock(PersonDataCopyFence.class), mock(AdministratorWorkspaceHold.class)),
                mock(AccountDeletion.class),
                mock(PlatformTransactionManager.class),
                mapper,
                jdbc,
                new SimpleMeterRegistry(),
                mock(PrivacyJournal.class),
                mock(ErasureJournal.class),
                mock(PersonDataReplyDeletions.class),
                mock(TextErasure.class));
    }

    @Test
    void shouldLockEvenAnActiveErasureBeforeReturningToAccountRecovery() {
        var request = new PersonDataRequest();
        request.startErasure(null);
        when(requests.lock(request.getId())).thenReturn(Optional.of(request));

        service.resumeInRecovery(request.getId(), Set.of());

        Mockito.verify(requests).lock(request.getId());
        Mockito.verifyNoMoreInteractions(requests);
        assertThat(request.getState()).isEqualTo(PersonDataRequest.State.ERASING);
    }

    @Test
    void shouldStopBeforeSelectingStoresWhenExactIdentityResolutionConflicts() {
        var identity = new PersonIdentity(7L, "42", null);
        when(resolver.resolve(null, List.of(identity)))
                .thenThrow(new ResponseStatusException(HttpStatus.CONFLICT, "Identity is linked to another account"));

        assertThatThrownBy(() -> service.preview(1L, null, List.of(identity)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");
        Mockito.verifyNoInteractions(registry, requests, suppression);
    }

    @Test
    void shouldRefuseAccountErasureIfAnIdentityMovedWhileWaitingForTheHold() {
        var moved = new PersonIdentity(7L, "42", null);
        when(resolver.resolve(1L, List.of()))
                .thenReturn(new PersonScope(1L, List.of(moved), List.of()))
                .thenReturn(new PersonScope(1L, List.of(), List.of()));

        assertThatThrownBy(() -> service.admitAccountErasure(1L))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("409");
        Mockito.verifyNoInteractions(registry, requests, suppression);
    }

    @Test
    void shouldCheckForSelfDeletionOnlyWhenThePersonHasAnAccountAndTheAdministratorIsAbsent() throws Exception {
        var self = withoutAdministrator(new PersonScope(1L, List.of(), List.of()));
        when(locks.lockStatus(1L)).thenReturn("ACTIVE");

        var failure = LoggedEvents.during(
                PersonDataService.class, "person_data.erasure.failed", () -> service.run(self.getId()));

        assertThat(self.getState()).isEqualTo(PersonDataRequest.State.FAILED);
        assertThat(failure)
                .singleElement()
                .satisfies(event -> assertThat(event)
                        .containsEntry("error.type", IllegalStateException.class.getName())
                        .doesNotContainKey("person_data.store"));
        Mockito.verifyNoInteractions(registry);

        var identity = new PersonIdentity(7L, "42", null);
        var person = new PersonScope(null, List.of(identity), List.of());
        var approved = withoutAdministrator(person);
        when(resolver.resolve(null, person.identities())).thenReturn(person);
        var module = mock(DataOwner.class);
        when(module.erase(ArgumentMatchers.any())).thenReturn(new DataOwner.Done(0));
        when(module.find(ArgumentMatchers.any()))
                .thenReturn(new DataOwner.Selected(new PersonDataSelection(List.of())));
        when(registry.names()).thenReturn(Set.of("profile"));
        when(registry.stores())
                .thenReturn(List.of(
                        new PersonDataRegistry.Store("profile", module, new DataOwner.Policy(true, false, false))));
        when(jdbc.queryForObject(anyString(), eq(Timestamp.class))).thenReturn(Timestamp.from(Instant.EPOCH));

        var unexpected = LoggedEvents.during(
                PersonDataService.class, "person_data.erasure.failed", () -> service.run(approved.getId()));

        assertThat(unexpected).isEmpty();
        assertThat(approved.getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
    }

    private PersonDataRequest withoutAdministrator(PersonScope scope) throws SQLException {
        var request = new PersonDataRequest();
        request.startErasure(null);
        request.setSelectedAgainAt(Instant.EPOCH);
        request.setScopeJson(mapper.writeValueAsString(scope));
        request.setSelectionsJson(mapper.writeValueAsString(Map.of("profile", new PersonDataSelection(List.of()))));
        var row = mock(ResultSet.class);
        when(row.getObject(1, Long.class)).thenReturn(null);
        when(row.getString(2)).thenReturn(request.getScopeJson());
        when(jdbc.query(anyString(), ArgumentMatchers.<RowMapper<Object>>any(), eq(request.getId())))
                .thenAnswer(call -> {
                    if (!call.<String>getArgument(0).contains("scope_json")) return List.of();
                    RowMapper<Object> read = call.getArgument(1);
                    return List.of(Objects.requireNonNull(read.mapRow(row, 0)));
                });
        when(requests.lock(request.getId())).thenReturn(Optional.of(request));
        return request;
    }

    @Test
    void shouldFreezeTheJobsAndResultsWhoseEvidenceContainsThePerson() {
        var identity = new PersonIdentity(7L, "42", null);
        UUID retainedJob = new UUID(0, 1);
        UUID copiedJob = new UUID(0, 2);
        UUID result = new UUID(0, 3);
        var resolved = new PersonScope(
                null, List.of(identity), List.of(), List.of(), List.of(), List.of(), List.of(retainedJob));
        var frozen = new PersonScope(
                null,
                List.of(identity),
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                List.of(retainedJob, copiedJob),
                List.of(),
                List.of(result));
        when(resolver.resolve(null, List.of(identity))).thenReturn(resolved);
        when(modules.withSources(DataOwner.Owner.REVIEWS, resolved)).thenReturn(frozen);
        when(registry.select(frozen)).thenReturn(Map.of());
        when(registry.counts(Map.of())).thenReturn(Map.of());

        var preview = service.preview(1L, null, List.of(identity));

        var scope = mapper.readValue(Objects.requireNonNull(preview.request().getScopeJson()), PersonScope.class);
        assertThat(scope.accountId()).isNull();
        assertThat(scope.derivedJobIds()).containsExactly(retainedJob, copiedJob);
        assertThat(scope.derivedCheckIds()).containsExactly(result);
    }
}
