package de.tum.cit.aet.hephaestus.work.integrations.figma;

import de.tum.cit.aet.hephaestus.accounts.access.RateLimit;
import de.tum.cit.aet.hephaestus.accounts.access.RateLimited;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Noun;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.connections.connection.ItemReaders.Purpose;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent.Target;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.connections.integrations.figma.FigmaApi;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.AdmittedWorkItemDTO;
import de.tum.cit.aet.hephaestus.work.api.WorkItemPageDTO;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

@TeamOnly
@WorkspaceScopedController
@ConditionalOnServerRole
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequestMapping("/work/figma/files")
@RequiredArgsConstructor
@Validated
public class FigmaFileController {
    private final WorkItems items;
    private final WorkReads reads;
    private final Clock clock;

    @Schema(name="FigmaFileList")
    public record FigmaFileListDTO(@NonNull List<AdmittedWorkItemDTO> files,@Nullable Integer nextOffset,boolean incomplete) {}
    @Schema(name="FigmaPart")
    public record FigmaPartDTO(@NonNull String place,ItemContent.@NonNull Kind kind,@NonNull String content) {}
    @Schema(name="FigmaFilePage")
    public record FigmaFilePageDTO(@NonNull WorkItemPageDTO work,@NonNull List<FigmaPartDTO> parts,@Nullable Gap gap) {}

    private static Optional<AdmittedWorkItemDTO> file(Authorized reader,String item,Address target) {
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

    @GetMapping
    @Operation(operationId="listFigmaFiles",summary="Find Figma files and FigJam boards by name")
    public ResponseEntity<FigmaFileListDTO> list(WorkspaceContext workspace,
            @RequestParam(defaultValue="") @Size(max=1024) String name,
            @RequestParam(defaultValue="0") @Min(0) @Max(2147483627) int offset) {
        long account = CurrentAccount.requireId();
        var matches = reads.find(workspace.id(),"figma",account,Purpose.VIEW,new Find(FigmaSync.KIND,name,new Page(offset,20)));
        var result = new ArrayList<AdmittedWorkItemDTO>();
        for (var match : matches.items()) {
            var reader = reads.bind(workspace.id(),match.connectionId(),account,Purpose.VIEW);
            file(reader,match.address().item(),match.address()).ifPresent(result::add);
        }
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new FigmaFileListDTO(result,
                matches.next().map(Page::offset).orElse(null),matches.gap().isPresent() && matches.next().isEmpty()));
    }

    @GetMapping("/{itemId}")
    @RateLimited(RateLimit.PROVIDER_CALL)
    @Operation(operationId="getFigmaFile",summary="Open pages, a frame, comments or versions from Figma")
    public ResponseEntity<FigmaFilePageDTO> open(WorkspaceContext workspace,@PathVariable @Pattern(regexp="[1-9][0-9]{0,18}") String itemId,
            @RequestParam(defaultValue="pages") @Pattern(regexp="pages|frame|comments|versions") String part,
            @RequestParam(required=false) @Pattern(regexp="[0-9]{1,30}(:[0-9]{1,20})?") @Nullable String member,
            @RequestParam(required=false) @Pattern(regexp="[A-Za-z0-9_-]{1,128}") @Nullable String version) {
        long numericId;
        try {
            numericId=Long.parseLong(itemId);
        } catch (NumberFormatException invalid) {
            throw new EntityNotFoundException("Figma file",itemId);
        }
        var address = new Address(FigmaSync.KIND,itemId,part,Optional.ofNullable(member),Optional.ofNullable(version));
        for (var item : items.items(workspace.id(),Set.of(numericId))) {
            var connection = item.connectionId();
            if (connection==null || item.removedAt()!=null || !item.kind().equals(FigmaSync.KIND)) continue;
            var reader = reads.bind(workspace.id(),connection,CurrentAccount.requireId(),Purpose.VIEW);
            var projection = reader.visibility(address);
            if (projection.isEmpty()) continue;
            var file = file(reader,itemId,address);
            if (file.isEmpty()) continue;
            var answer = reader.open(address);
            if (answer==Gap.REFUSED || !projection.equals(reader.visibility(address))) continue;
            var content = answer instanceof Content found ? found : null;
            var work = new WorkItemPageDTO(file.orElseThrow(),content==null ? null : content.value().version(),
                    clock.instant(),List.of(),null,null,null);
            List<FigmaPartDTO> parts = content==null ? List.of() : content.value().parts().stream()
                    .map(value -> new FigmaPartDTO(value.place(),value.kind(),value.content())).toList();
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                    new FigmaFilePageDTO(work,parts,content==null ? (Gap)answer : content.gap().orElse(null)));
        }
        throw new EntityNotFoundException("Figma file",itemId);
    }
}
