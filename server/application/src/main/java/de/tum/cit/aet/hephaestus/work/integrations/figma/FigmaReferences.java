package de.tum.cit.aet.hephaestus.work.integrations.figma;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Noun;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent.Target;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaApi;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.connections.connection.ItemReaders.Purpose;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.AdmittedWorkItemDTO;
import de.tum.cit.aet.hephaestus.work.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemReferenceSource;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
record FigmaReferences(WorkReads reads) implements ItemReferenceSource.Local {
    @Override public Map<Long,ProviderReference> references(long workspaceId,long accountId,Collection<ItemRef> items) {
        var result = new HashMap<Long,ProviderReference>();
        var readers = new HashMap<Long,Authorized>();
        for (var item : items) {
            var connection = item.connectionId();
            if (item.workspaceId()!=workspaceId || !item.kind().equals(FigmaFileDescriptor.FILE) || connection==null) continue;
            try {
                var reader = readers.computeIfAbsent(connection,id -> reads.bind(workspaceId,id,accountId,Purpose.VIEW));
                String id = Long.toString(item.itemId());
                file(reader,id,new Address(FigmaSync.KIND,id,"pages",Optional.empty(),Optional.empty()))
                        .ifPresent(value -> result.put(item.itemId(),value.reference()));
            } catch (SecurityException unavailable) {
                // A disconnected source can remain in the directory.
            }
        }
        return Map.copyOf(result);
    }

    static Optional<AdmittedWorkItemDTO> file(Authorized reader,String item,Address target) {
        var title = new Address(FigmaSync.KIND,item,"metadata",Optional.empty(),Optional.empty());
        if (!reader.provider().equals("figma") || !(reader.open(title) instanceof Content content)) return Optional.empty();
        var link = reader.link(new Target(target,target.member()));
        if (link.isEmpty()) return Optional.empty();
        var origin = Origin.connection(reader.connectionId(),IntegrationKind.FIGMA,FigmaApi.ORIGIN.toString());
        var fields = content.value().parts();
        var noun = fields.get(1).content().equalsIgnoreCase("figjam")
                ? new Noun("FigJam board","FigJam boards") : new Noun("Figma design","Figma designs");
        var scope = fields.get(2).content();
        String project = scope.startsWith("folder:") ? "Project "+scope.substring(7) : null;
        var reference = new Visible("AVAILABLE",item,FigmaSync.KIND,origin,noun,null,
                fields.getFirst().content(),project,link.orElseThrow().toASCIIString(),null,null,null,null,item);
        return Optional.of(new AdmittedWorkItemDTO(item,FigmaSync.KIND,reference,null,null));
    }

}
