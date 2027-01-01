package de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.item;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidencePiece;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.Outline;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineApiException;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.contract.OutlineContent;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.documentation.OutlineReaders;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository.DocumentAccess;
import de.tum.cit.aet.hephaestus.context.integrations.outline.sync.jobs.OutlineDocumentUsers;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Optional;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
class OutlineEvidenceReader implements EvidenceReader.Checked {
    private final Outline sources;
    private final OutlineContent client;
    private final OutlineReaders viewers;
    private final OutlineDocumentRepository documents;
    private final OutlineReferences references;

    @Override
    public boolean supports(ItemKind kind) {
        return references.supports(kind);
    }

    private record Target(Outline.Access grant, DocumentAccess access) {}

    private Optional<Target> target(Request request) {
        var item = request.item();
        var connection = item.connectionId();
        var document = documents.mirrorId(item);
        if (connection == null || document == null || !supports(item.kind())) return Optional.empty();
        long workspace = item.workspaceId();
        var source = sources.recorded(workspace, connection).orElse(null);
        if (source == null) return Optional.empty();
        var viewer = viewers.viewer(workspace, request.reader(), source).orElse(null);
        if (viewer == null) return Optional.empty();
        return sources.access(workspace, connection)
                .filter(grant -> grant.grant().credentialGeneration() == viewer.credential()
                        && grant.grant().lifecycleGeneration() == viewer.lifecycle())
                .flatMap(grant -> documents
                        .documentAccess(workspace, source, viewer, document, true)
                        .map(row -> new Target(grant, row)));
    }

    /** The caller opens a fresh snapshot after the network check. A new link or version needs a new check. */
    @Override
    @Transactional(propagation = Propagation.NEVER)
    public Optional<Supplier<EvidencePiece>> authorize(Request request) {
        if (request.citation() == null || request.discussion()) return Optional.empty();
        var before = target(request);
        if (before.isEmpty()) return Optional.empty();
        var target = before.get();
        try {
            if (OutlineDocumentUsers.verified(client, target.grant(), target.access())
                    .isEmpty()) return Optional.empty();
        } catch (OutlineApiException failed) {
            return Optional.empty();
        }
        return Optional.of(
                () -> before.equals(target(request)) ? references.readPassage(request) : EvidencePiece.UNAVAILABLE);
    }
}
