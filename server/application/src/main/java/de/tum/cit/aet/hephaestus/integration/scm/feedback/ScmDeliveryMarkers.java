package de.tum.cit.aet.hephaestus.integration.scm.feedback;

import de.tum.cit.aet.hephaestus.core.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.core.action.DeliveryMarkers;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.integration.core.connection.ActiveScmConnections;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.connection.SourceProviderNamespaces;
import de.tum.cit.aet.hephaestus.integration.core.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.spi.WorkMarkerReader;
import de.tum.cit.aet.hephaestus.integration.scm.spi.WorkMarkerReader.ReadFailure;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ScmDeliveryMarkers implements DeliveryMarkers {
    private static final Pattern TARGET = Pattern.compile("(github|gitlab):([1-9][0-9]*)([#!])([1-9][0-9]*)");
    private final RepositoryRepository repositories;
    private final ActiveScmConnections connections;
    private final IdentityProviderLookup providers;
    private final List<WorkMarkerReader> readers;

    @Override
    public boolean reads(Class<? extends MarkerTarget> kind) {
        return kind == WorkItem.class;
    }

    @Override
    public Lookup find(long workspaceId, MarkerTarget target, String deliveryKey) {
        return lookup(read(workspaceId, target), deliveryKey);
    }

    static Lookup lookup(Read read, String deliveryKey) {
        if (read instanceof Incomplete incomplete) return new Unknown(incomplete.reason());
        var matches = ((Complete) read)
                .markers().stream()
                        .filter(marker -> !marker.draft() && marker.key().equals(deliveryKey))
                        .distinct()
                        .toList();
        if (matches.isEmpty()) return new Absent();
        var parts = matches.stream().map(Marker::part).filter(Objects::nonNull).toList();
        var first = matches.getFirst();
        if (new HashSet<>(parts).size() != matches.size()
                || matches.stream()
                        .anyMatch(marker -> !Objects.equals(first.lane(), marker.lane())
                                || !Objects.equals(first.gen(), marker.gen()))) return new Unknown("duplicate-key");
        var ordered = matches.stream()
                .sorted(Comparator.comparing((Marker marker) -> !"summary".equals(marker.part()))
                        .thenComparing(marker -> Objects.requireNonNull(marker.part())))
                .toList();
        return new Found(
                ordered.getFirst().nativeRef(),
                ordered.stream()
                        .map(marker -> Objects.requireNonNull(marker.part()))
                        .toList());
    }

    @Override
    public Read read(long workspaceId, MarkerTarget target) {
        if (TransactionSynchronizationManager.isActualTransactionActive()) return new Incomplete("transaction-active");
        if (!(target instanceof WorkItem work)) return new Incomplete("no-binding");
        var address = TARGET.matcher(work.providerTarget());
        if (!address.matches()) return new Incomplete("no-binding");
        try {
            var kind = "github".equals(address.group(1)) ? IntegrationKind.GITHUB : IntegrationKind.GITLAB;
            boolean mergeRequest = "!".equals(address.group(3));
            if (kind == IntegrationKind.GITHUB && mergeRequest) return new Incomplete("no-binding");
            long repositoryId = Long.parseLong(address.group(2));
            int number = Integer.parseInt(address.group(4));
            var credential = connections
                    .withReadOnlyToken(workspaceId)
                    .filter(connection -> connection.kind() == kind)
                    .orElseThrow(() -> new ReadFailure("no-binding"));
            long providerId = PersonSourceNamespace.from(
                            kind.name(), SourceProviderNamespaces.configuredUrl(credential.config()))
                    .flatMap(namespace -> providers.findId(IdentityProviderType.from(kind), namespace.serverUrl()))
                    .orElseThrow(() -> new ReadFailure("no-binding"));
            var bindings = repositories.findMonitoredPaths(workspaceId, repositoryId, providerId);
            if (bindings.size() != 1) return new Incomplete("no-binding");
            var reader = readers.stream()
                    .filter(adapter -> adapter.kind() == kind)
                    .findFirst()
                    .orElseThrow(() -> new ReadFailure("no-binding"));
            var targetBinding = new WorkMarkerReader.Target(bindings.getFirst(), repositoryId, number, mergeRequest);
            var markers = new ArrayList<Marker>();
            reader.read(credential, targetBinding, part -> add(part, markers));
            if (!connections.isCurrent(workspaceId, credential)) return new Incomplete("no-binding");
            return new Complete(List.copyOf(markers));
        } catch (ReadFailure failure) {
            return new Incomplete(failure.reason());
        } catch (RuntimeException failure) {
            return new Incomplete("read-failed");
        }
    }

    private static void add(WorkMarkerReader.NativePart part, List<Marker> markers) {
        if (!part.own()) {
            if (part.body().contains("<!-- hephaestus:v1")) throw new ReadFailure("unverified-marker");
            return;
        }
        var parsed = DeliveryKeys.trailingWorkMarkers(part.body());
        if (parsed.isEmpty()) return;
        if (parsed.size() > 1) throw new ReadFailure("unverified-marker");
        var marker = parsed.getFirst();
        boolean anchored = marker.part().startsWith("line-") || marker.part().startsWith("file-");
        var noteForm = part.onLine() ? NoteForm.LINE : NoteForm.FILE;
        markers.add(new Marker(
                marker.key(),
                part.nativeRef(),
                anchored ? part.threadRef() : null,
                marker.lane(),
                marker.gen(),
                marker.part(),
                null,
                List.of(),
                part.draft(),
                anchored && !part.draft() ? noteForm : null));
    }
}
