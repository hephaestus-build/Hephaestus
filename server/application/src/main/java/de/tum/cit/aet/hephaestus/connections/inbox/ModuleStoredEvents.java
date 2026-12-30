package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Answers the modules that own the content of the inbox. {@link ProviderEventStore} is its queue. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ModuleStoredEvents implements StoredEvents {
    private final ProviderEventRepository events;
    private final PersonDataCopyFence copyFence;
    private final ProviderEventConsumerProperties properties;

    @Override
    @Transactional
    public int deleteResource(long workspaceId, IntegrationKind provider, String resource) {
        if (ProviderEventDispatch.isHandling()) ProviderEventStore.hold(copyFence);
        List<ProviderEventRepository.ErasedRow> erased = events.deleteResource(workspaceId, provider.path(), resource);
        ProviderEventDispatch.erasedByHandler(erased);
        return erased.size();
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int deleteForDisconnect(long workspaceId, IntegrationKind provider) {
        if (ProviderEventDispatch.isHandling()) ProviderEventStore.hold(copyFence);
        var erased = events.deleteForDisconnect(workspaceId, provider.path());
        ProviderEventDispatch.erasedByHandler(erased);
        return erased.size();
    }

    @Override
    @Transactional
    public int endAbout(long workspaceId, IntegrationKind provider, String resource) {
        return endAbout(workspaceId, provider, null, resource);
    }

    @Override
    @Transactional
    public int endAbout(long workspaceId, IntegrationKind provider, long connectionId, String resource) {
        return endAbout(workspaceId, provider, Long.valueOf(connectionId), resource);
    }

    private int endAbout(long workspaceId, IntegrationKind provider, @Nullable Long connectionId, String resource) {
        if (ProviderEventDispatch.isHandling()) ProviderEventStore.hold(copyFence);
        long handled = ProviderEventDispatch.handledEvent().orElse(0);
        return events.endAbout(workspaceId, provider.path(), connectionId, resource, handled);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public int endNaming(
            long workspaceId, IntegrationKind provider, Collection<String> names, Predicate<byte[]> matches) {
        List<Long> ids = events.unhandledNaming(workspaceId, provider.path(), names.toArray(String[]::new)).stream()
                .filter(event -> matches.test(event.getPayload()))
                .map(ProviderEventRepository.ContentRow::getId)
                .toList();
        return ids.isEmpty() ? 0 : events.endUnhandled(workspaceId, provider.path(), ids);
    }

    @Override
    @Transactional(readOnly = true)
    @WorkspaceAgnostic("The event of this thread names the workspace; only rows of that workspace match")
    public boolean followsOpenEvent() {
        var event = ProviderEventDispatch.handledEvent();
        return event.isPresent() && events.hasEarlierOpen(event.getAsLong());
    }

    @Override
    @Transactional(readOnly = true)
    @WorkspaceAgnostic("The event of this thread names the workspace; only rows of that workspace match")
    public List<byte[]> laterOpenPayloads() {
        var event = ProviderEventDispatch.handledEvent();
        return event.isPresent() ? events.laterOpenPayloads(event.getAsLong()) : List.of();
    }

    @Override
    public boolean isTooLateToRespond() {
        return ProviderEventDispatch.isTooLateToRespond();
    }

    @Override
    public boolean isTooLateToRespond(@Nullable Instant actedAt) {
        return isTooLateToRespond()
                || actedAt == null
                || !actedAt.plus(properties.retry().transientWindow()).isAfter(Instant.now());
    }
}
