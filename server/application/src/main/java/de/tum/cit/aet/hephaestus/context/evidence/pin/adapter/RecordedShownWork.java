package de.tum.cit.aet.hephaestus.context.evidence.pin.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.context.evidence.ShownWork;
import de.tum.cit.aet.hephaestus.context.evidence.pin.ArtifactRecords;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SourceItems;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Joins what the mirrors of the tools, the events and the copies of read work say about a person. */
@Component
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
class RecordedShownWork implements ShownWork {
    private final ArtifactRecords records;
    private final Workspaces spaces;
    private final RecordedScmWork scm;
    private final SourceItems.DocumentImports documents;
    private final List<Source> tools;

    @Override
    public Map<Long, Shown> of(PersonScope person) {
        var shown = new HashMap<Long, Shown>();
        for (long workspace : spaces.allIds()) {
            var work = records.inWorkspace(workspace, () -> work(workspace, person));
            work.values().stream()
                    .min(Comparator.naturalOrder())
                    .ifPresent(since -> shown.put(workspace, new Shown(since, work.keySet())));
        }
        return shown;
    }

    private Map<String, Instant> work(long workspace, PersonScope person) {
        var work = new HashMap<String, Instant>();
        records.work(
                        workspace,
                        person.accountId(),
                        person.userIds(),
                        // The rows of a document open only inside their workspace.
                        documents.itemIds(person.outlineDocumentIds()),
                        person.identities().stream()
                                .map(SourceDependencies::writer)
                                .toArray(String[]::new))
                .forEach((item, since) -> add(work, Looked.item(item), since));
        for (var stored : scm.showing(workspace, person))
            add(work, stored.code() ? Looked.code(stored.itemId()) : Looked.item(stored.itemId()), stored.since());
        for (var tool : tools) tool.of(workspace, person).forEach((item, since) -> add(work, Looked.item(item), since));
        return work;
    }

    private static void add(Map<String, Instant> work, String looked, Instant since) {
        work.merge(looked, since, (one, other) -> one.isBefore(other) ? one : other);
    }
}
