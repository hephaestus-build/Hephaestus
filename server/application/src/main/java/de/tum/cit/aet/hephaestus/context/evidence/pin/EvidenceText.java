package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure.Request;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/** The caller holds the exclusive copy fence. Each database page ends before any object read. */
@Component
@RequiredArgsConstructor
@ConditionalOnServerRole
class EvidenceText implements TextErasure.Store {
    private final ArtifactRecords records;
    private final EvidenceService evidence;
    private final Clock clock;

    @Override
    public Set<String> tables() {
        return Set.of("artifact");
    }

    @Override
    public void collect(Request request, Consumer<String> words) {
        scan(request, words, null);
    }

    @Override
    public long replace(Request request, UnaryOperator<String> redact) {
        return scan(request, null, redact);
    }

    private long scan(Request request, @Nullable Consumer<String> words, @Nullable UnaryOperator<String> redact) {
        var writers = request.person().identities().stream()
                .map(SourceDependencies::writer)
                .toArray(String[]::new);
        var workspace = request.workspaceId();
        long changed = 0;
        var after = new UUID(0, 0);
        while (true) {
            var page = records.page(workspace, after, writers, words != null);
            if (page.isEmpty()) return changed;
            after = page.getLast().row().id();
            for (var copy : page) {
                var row = copy.row();
                var meta = row.metadata();
                if (meta == null || !row.state().equals("ready")) continue;
                switch (meta.authority()) {
                    case "part" -> {
                        var parts = new SharedParts(records, evidence.storage(), clock);
                        var identity = meta.pin().path("identity").asString();
                        var text = parts.decrypt(workspace, identity, row);
                        var body = EvidenceService.JSON.readValue(text, ItemEvidence.Body.class);
                        if (words != null) {
                            var content = body.content();
                            content.fields().values().forEach(words);
                            for (var part : content.parts()) {
                                words.accept(part.content());
                                part.fields().values().forEach(words);
                            }
                            continue;
                        }
                        // A changed locator no longer identifies the original passage.
                        var matcher = Objects.requireNonNull(redact);
                        if (copy.members().stream().anyMatch(member -> !member.equals(matcher.apply(member)))
                                || body.content().parts().stream()
                                        .anyMatch(part -> !part.partKey().equals(matcher.apply(part.partKey())))) {
                            records.redact(workspace, row.id(), null);
                            break;
                        }
                        var replacement = replace(body, matcher);
                        if (body.equals(replacement)) continue;
                        var kept = parts.keep(
                                workspace,
                                identity,
                                EvidenceService.JSON.writeValueAsString(replacement),
                                replacement.image().isEmpty(),
                                meta.dependencies(),
                                meta.accounts(),
                                () -> records.hold(workspace, row.id()));
                        records.redact(workspace, row.id(), kept.id());
                    }
                    case "receipt", "inventory" -> {
                        if (redact == null) continue;
                        var shared = new SharedParts(records, evidence.storage(), clock, meta.authority());
                        var text = shared.decrypt(workspace, EvidenceQuery.text(meta.pin(), "identity"), row);
                        if (!containsMatch(EvidenceService.JSON.readTree(text), redact)) continue;
                        records.redact(workspace, row.id(), null);
                    }
                    case ArtifactIndex.DETAIL -> {
                        if (redact == null) continue;
                        var bytes = meta.key()
                                .get(
                                        evidence.storage(),
                                        workspace,
                                        row.id(),
                                        Objects.requireNonNull(row.version()),
                                        meta.bytes());
                        var text = new String(bytes, StandardCharsets.UTF_8);
                        if (text.equals(redact.apply(text))) continue;
                        records.retireDetails(workspace, List.of(Objects.requireNonNull(meta.reviewId())));
                    }
                    default -> {
                        var bytes = evidence.bytes(workspace, copy.request(), row);
                        var snapshot = EvidenceService.JSON
                                .readValue(bytes, EvidenceService.Manifest.class)
                                .snapshot();
                        var entries = snapshot.sections().stream().flatMap(section -> section.entries().stream());
                        if (words != null) {
                            entries.filter(entry -> entry.writers().stream()
                                            .anyMatch(request.person().identities()::contains))
                                    .map(SourceOperations.Entry::text)
                                    .forEach(words);
                            continue;
                        }
                        // A signed pin cannot be rewritten without invalidating the quotes admitted against it.
                        if (entries.noneMatch(entry -> !entry.text()
                                .equals(Objects.requireNonNull(redact).apply(entry.text())))) continue;
                        records.redact(workspace, row.id(), null);
                    }
                }
                changed++;
            }
        }
    }

    private static boolean containsMatch(JsonNode value, UnaryOperator<String> redact) {
        if (value.isString()) return !value.asString().equals(redact.apply(value.asString()));
        for (var child : value) if (containsMatch(child, redact)) return true;
        return false;
    }

    /** Everything that a person can have written: words, the values of fields, names, quotes and links. */
    static ItemEvidence.Body replace(ItemEvidence.Body body, UnaryOperator<String> redact) {
        var old = body.content();
        var parts = old.parts().stream()
                .map(part -> {
                    var by = part.by();
                    return new ItemContent.Part(
                            part.partType(),
                            part.partKey(),
                            part.version(),
                            part.format(),
                            redact.apply(part.content()),
                            fields(part.fields(), redact),
                            by == null
                                    ? null
                                    : new ItemContent.Written(by.writer(), kept(by.name(), redact), by.time()),
                            part.parent(),
                            about(part.about(), redact),
                            part.about() == null ? null : about(part.aboutNow(), redact),
                            part.links().stream()
                                    .filter(link -> link.toString().equals(redact.apply(link.toString())))
                                    .toList());
                })
                .toList();
        var people = old.people().stream()
                .map(person -> new ItemContent.Person(person.role(), person.identity(), kept(person.name(), redact)))
                .toList();
        var versions = old.versions()
                .map(saved -> saved.stream()
                        .map(version -> new ItemContent.Version(
                                version.id(),
                                version.time(),
                                version.author(),
                                kept(version.authorName(), redact),
                                kept(version.name(), redact)))
                        .toList());
        return new ItemEvidence.Body(
                new ItemContent(
                        old.item(), old.version(), fields(old.fields(), redact), people, old.counts(), versions, parts),
                body.gap(),
                body.missing(),
                body.writers(),
                body.fieldAuthors(),
                body.authors(),
                body.image());
    }

    private static Map<String, String> fields(Map<String, String> fields, UnaryOperator<String> redact) {
        var result = new HashMap<String, String>();
        fields.forEach((name, value) -> result.put(name, redact.apply(value)));
        return result;
    }

    /** A name or a quote is one value. A changed one is gone: half of it would still name the person. */
    private static @Nullable String kept(@Nullable String value, UnaryOperator<String> redact) {
        return value != null && value.equals(redact.apply(value)) ? value : null;
    }

    private static ItemContent.@Nullable About about(ItemContent.@Nullable About about, UnaryOperator<String> redact) {
        if (about == null) return null;
        var location = about.location().filter(at -> {
            for (var words : new String[] {at.quote(), at.quoteBefore(), at.quoteAfter()})
                if (words != null && !words.equals(redact.apply(words))) return false;
            return true;
        });
        return new ItemContent.About(about.part(), location, about.version());
    }
}
