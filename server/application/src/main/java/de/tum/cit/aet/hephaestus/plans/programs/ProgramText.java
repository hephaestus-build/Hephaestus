package de.tum.cit.aet.hephaestus.plans.programs;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure.Request;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Takes the words that mention or quote an erased person out of each draft and each published version. What an admin
 * wrote belongs to the workspace: the program stays, and only the reference to its author goes.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class ProgramText implements TextErasure.Store {
    private final ProgramRepository programs;
    private final ProgramVersionRepository versions;
    private final ProgramDocuments documents;
    private final WorkspaceLocks workspaces;
    private final OwnerScope owners;
    private final Clock clock;

    @Override
    public Set<String> tables() {
        return Set.of("plan_program", "plan_program_version");
    }

    /**
     * No text of a program is the person's own. The search leaves out a workspace where nobody supplies a text, and a
     * program can name somebody who never wrote there. The empty text keeps such a workspace in the search.
     */
    @Override
    @Transactional(readOnly = true)
    public void collect(Request request, Consumer<String> words) {
        long workspaceId = request.workspaceId();
        owners.ofWorkspaceJob(workspaceId);
        boolean named = programs.findByWorkspaceIdOrderByUpdatedAtDescIdAsc(workspaceId).stream()
                .anyMatch(program -> documents.mentions(
                                program.getDraft(), request.person().names())
                        || versions.findByWorkspaceIdAndIdProgramId(workspaceId, program.getId()).stream()
                                .anyMatch(version -> documents.mentions(
                                        version.getDocument(), request.person().names())));
        if (named) words.accept("");
    }

    /** The revision moves on, so an admin who still sees the words cannot save them again by accident. */
    @Override
    @Transactional
    public long replace(Request request, UnaryOperator<String> redact) {
        long workspaceId = request.workspaceId();
        owners.ofWorkspaceJob(workspaceId);
        workspaces.holdForErasure(List.of(workspaceId));
        long changed = 0;
        for (var id : programs.findIds(workspaceId)) {
            var program = programs.lock(workspaceId, id).orElse(null);
            if (program == null) continue;
            for (var version : versions.findByWorkspaceIdAndIdProgramId(workspaceId, id)) {
                var rest = documents.erase(version.getDocument(), redact);
                if (rest.equals(version.getDocument())) continue;
                changed += versions.erase(workspaceId, id, version.getId().number(), rest.toString());
            }
            var rest = documents.erase(program.getDraft(), redact);
            if (rest.equals(program.getDraft())) continue;
            program.erase(rest);
            program.changed(clock.instant().truncatedTo(ChronoUnit.MICROS));
            changed++;
        }
        return changed;
    }
}
