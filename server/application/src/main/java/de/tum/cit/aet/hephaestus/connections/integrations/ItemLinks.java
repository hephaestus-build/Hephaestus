package de.tum.cit.aet.hephaestus.connections.integrations;

import de.tum.cit.aet.hephaestus.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.connections.integrations.AccessRule.Request;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemContent.Target;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.net.URI;
import java.util.Optional;
import java.util.Set;

/** One authorized reader and origin per connection. Never follow a redirect or fetch a supplied URL. */
record ItemLinks<A extends AccessParameters>(
        URI origin, ItemContent.Links<A> links, ItemReads<ItemContent, ItemContent, A> reads, PartReads<A> reader) {
    private boolean matches(URI url) {
        return url.getHost() != null
                && url.getRawUserInfo() == null
                && url.getScheme().equalsIgnoreCase(origin.getScheme())
                && url.getHost().equalsIgnoreCase(origin.getHost())
                && url.getPort() == origin.getPort()
                && url.normalize().equals(url);
    }

    Optional<ItemContent.Destination> destination(URI url) {
        if (!url.isAbsolute() || !matches(url)) return Optional.empty();
        return links.destination(origin, url)
                .map(to -> new ItemContent.Destination(
                        new CanonicalDigest()
                                .add(reader.provider())
                                .add(origin.toString())
                                .add(to.key())
                                .hex(),
                        to.part(),
                        to.member(),
                        to.place(),
                        to.version()));
    }

    Optional<Target> match(URI url) {
        if (!url.isAbsolute() || !matches(url)) return Optional.empty();
        var request = new Request(reader.purpose(), Set.of());
        return reads.read(request, access -> links.parse(access, origin, url))
                .filter(target -> reader.covers(target.address()));
    }

    Optional<Target> resolve(URI url) {
        return match(url).flatMap(target -> {
            var address = target.address();
            if (!(reader.open(address) instanceof Content opened)) return Optional.empty();
            var content = opened.value();
            var place = target.place()
                    .flatMap(id -> links.locate(id, content))
                    .filter(id -> content.parts().stream()
                            .anyMatch(part -> part.place().equals(id)));
            if (target.place().isPresent() && place.isEmpty()) return Optional.empty();
            var exact = address.at(content.version());
            if (!reader.covers(exact)) return Optional.empty();
            return Optional.of(new Target(exact, place));
        });
    }

    Optional<URI> link(Target target) {
        var address = target.address();
        if (!reader.covers(address)) return Optional.empty();
        var request = new Request(reader.purpose(), Set.of(address.part()));
        var uri = reads.read(request, access -> links.link(access, origin, target));
        return resolve(uri)
                .filter(found -> address.at(found.address().version().orElseThrow())
                                .equals(found.address())
                        && (address.version().isEmpty()
                                || address.version().equals(found.address().version()))
                        && target.place().equals(found.place()))
                .map(ignored -> uri);
    }
}
