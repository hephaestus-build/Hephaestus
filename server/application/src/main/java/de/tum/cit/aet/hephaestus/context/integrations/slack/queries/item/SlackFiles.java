package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import com.slack.api.model.File;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageGrant;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageRequests;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackCalls;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageDetails;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackParts.View;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
class SlackFiles {
    private final MessageRequests grants;
    private final SlackMessageService slack;
    private final SlackCalls calls;

    private record Shared(ItemContent.Part part, File source) {
        @Override
        public String toString() {
            return "Slack attachment";
        }
    }

    private record Listing(String version, MessageGrant grant, List<Shared> shared) {}

    private Optional<Listing> listing(View view, Address address) {
        var team = view.team();
        var row = view.row();
        var grant = grants.findWithBot(
                        team.workspaceId(), team.connection().connectionId(), row.team(), ConnectionPurpose.WORK)
                .orElse(null);
        if (grant == null || view.discussion().partial()) return Optional.empty();
        var page = slack.currentPage(grant, row.channel(), row.root(), row.root(), row.latest())
                .orElse(null);
        if (page == null || !page.scopes().files()) return Optional.empty();
        var digest = new CanonicalDigest().add(view.version());
        var shared = new ArrayList<Shared>();
        var seen = new HashSet<String>();
        for (var message : page.messages()) {
            if (message.getTs() == null || !seen.add(message.getTs())) return Optional.empty();
            var turn = view.discussion().messages().stream()
                    .filter(t -> t.ts().equals(message.getTs())
                            && t.author().equals(message.getUser())
                            && t.text().equals(message.getText())
                            && t.edited() == (message.getEdited() != null))
                    .findFirst()
                    .orElse(null);
            if (turn == null || !row.root().equals(turn.reply() ? message.getThreadTs() : message.getTs())) continue;
            var details = SlackMessageDetails.observed(message, row.team(), row.channel(), page.scopes());
            if (details == null || details.files().isEmpty()) continue;
            for (var source : message.getFiles()) {
                if (source == null || source.getId() == null) continue;
                var file = details.files().get(source.getId());
                if (file == null) continue;
                String key = turn.ts() + "/" + source.getId();
                String caption = file.name() == null ? file.type() : SlackParts.visibleText(file.name());
                digest.add(key)
                        .add(file.type())
                        .add(Long.toString(file.bytes()))
                        .add(caption);
                if (address.partKey().filter(m -> !key.equals(m)).isPresent()) continue;
                boolean image = Set.of("png", "jpg", "jpeg").contains(file.type());
                var format = image ? ItemContent.Format.IMAGE : ItemContent.Format.FILE;
                var links = image || turn.url() == null ? List.<URI>of() : List.of(URI.create(turn.url()));
                var by = SlackParts.written(view, turn);
                // The version comes below: it is a digest of all files of the thread.
                shared.add(new Shared(
                        new ItemContent.Part(PartType.ATTACHMENT, key, key, format, caption)
                                .links(links)
                                .by(by.writer(), by.name(), by.time())
                                .in(ItemContent.PartRef.of(PartType.COMMENT, turn.ts())),
                        source));
            }
        }
        var version = digest.hex();
        if (shared.isEmpty()
                || address.version().filter(v -> !v.equals(version)).isPresent()) return Optional.empty();
        return Optional.of(new Listing(
                version,
                grant,
                shared.stream()
                        .map(file -> new Shared(file.part().at(version), file.source()))
                        .toList()));
    }

    Optional<String> visibility(View view, Address address) {
        return listing(view, address).map(Listing::version);
    }

    ItemParts.Answer open(View view, Address address) {
        var listing = listing(view, address).orElse(null);
        if (listing == null) return Gap.UNAVAILABLE;
        var parts = listing.shared().stream().map(Shared::part).toList();
        return new ItemParts.Content(
                new ItemContent(address.item(), listing.version(), parts), Set.of(), Optional.empty());
    }

    ItemParts.ImageRead image(View view, Address address) {
        var listing = listing(view, address).orElse(null);
        if (listing == null || listing.shared().size() != 1) return Gap.UNAVAILABLE;
        var file = listing.shared().getFirst();
        if (file.part().format() != ItemContent.Format.IMAGE) return Gap.UNSUPPORTED;
        var source = file.source();
        if (source.getUrlPrivate() == null
                || source.getFiletype() == null
                || source.getSize() == null
                || !listing.grant().teamId().equals(source.getUserTeam())) return Gap.REFUSED;
        return calls.image(listing.grant(), source.getUrlPrivate(), source.getFiletype(), source.getSize());
    }
}
