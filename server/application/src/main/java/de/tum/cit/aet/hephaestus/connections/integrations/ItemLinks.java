package de.tum.cit.aet.hephaestus.connections.integrations;

import de.tum.cit.aet.hephaestus.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.connections.integrations.AccessRule.Request;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent.Target;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads.Snapshot;
import java.net.URI;
import java.util.Optional;
import org.springframework.modulith.NamedInterface;

/** One authorized reader and origin per connection. Never follow a redirect or fetch a supplied URL. */
@NamedInterface(name = "integrations", propagate = false)
public record ItemLinks<A extends AccessParameters>(URI origin, ItemContent.Links<A> links, ItemReads<ItemContent, ItemContent, A> reads) {
    private boolean matches(URI url) {
        return url.getHost() != null
                && url.getRawUserInfo() == null
                && url.getScheme().equalsIgnoreCase(origin.getScheme())
                && url.getHost().equalsIgnoreCase(origin.getHost())
                && url.getPort() == origin.getPort()
                && url.normalize().equals(url);
    }

    public Optional<Target> resolve(Request request, URI url) {
        if (!url.isAbsolute() || !matches(url)) return Optional.empty();
        return reads.read(request, access -> links.parse(access, origin, url)).flatMap(target -> {
            var content = target.version()
                    .map(version -> reads.evidence(request, new Snapshot(target.item(), version, Optional.empty())))
                    .orElseGet(() -> reads.get(request, target.item()));
            return content.filter(item -> item.item().equals(target.item())
                            && target.version().map(item.version()::equals).orElse(true))
                    .flatMap(item -> {
                        var place = target.place()
                                .flatMap(id -> links.locate(id, item))
                                .filter(id -> item.parts().stream()
                                        .anyMatch(part -> part.place().equals(id)));
                        if (target.place().isPresent() && place.isEmpty()) return Optional.empty();
                        return Optional.of(new Target(item.item(), Optional.of(item.version()), place));
                    });
        });
    }

    public Optional<URI> link(Request request, Target target) {
        var uri = reads.read(request, access -> links.link(access, origin, target));
        return resolve(request, uri)
                .filter(found -> found.item().equals(target.item())
                        && (target.version().isEmpty() || target.version().equals(found.version()))
                        && target.place().equals(found.place()))
                .map(ignored -> uri);
    }
}
