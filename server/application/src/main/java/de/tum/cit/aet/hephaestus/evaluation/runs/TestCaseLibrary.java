package de.tum.cit.aet.hephaestus.evaluation.runs;

import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpCallGrant;
import de.tum.cit.aet.hephaestus.accounts.signin.grants.McpScope;
import de.tum.cit.aet.hephaestus.evaluation.cases.Expectations;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO.AboutDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO.ExpectationDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.CalibrationDTO.TestCaseDTO;
import de.tum.cit.aet.hephaestus.evaluation.runs.dto.SaveCaseRequestDTO;
import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.learning.LearningEntries.Version;
import de.tum.cit.aet.hephaestus.learning.LearningState;
import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.StandingWorkspaceAccess;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedCaseDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.SavedCases;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

/** Saved test cases are available even on a server that does not run workflows. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class TestCaseLibrary {
    private final SavedCases cases;
    private final ItemTests work;
    private final Expectations expectations;
    private final LearningEntries practices;
    private final StandingWorkspaceAccess access;

    private long owner(long ws) {
        long account = PersonAct.fromPrincipal().requireSelf();
        if (McpCallGrant.current().filter(grant -> grant.workspaceId() != ws).isPresent()
                || !access.mayAdminister(ws, account)) throw new IllegalArgumentException("denied");
        return account;
    }

    /** The test cases that this admin may open now, each with what its practices must find. */
    public CursorPageDTO<TestCaseDTO> listTestCases(long ws, @Nullable String cursor, int size) {
        long account = owner(ws);
        boolean notes = McpCallGrant.current()
                .map(grant -> grant.scopes().contains(McpScope.PRACTICES_WRITE))
                .orElse(true);
        var page = cases.list(PersonAct.fromPrincipal(), ws, cursor, size);
        var ids = page.content().stream().map(SavedCaseDTO::caseRef).toList();
        var stored = expectations.ofCases(ws, ids);
        var versions =
                versions(ws, stored.values().stream().flatMap(List::stream).toList());
        return new CursorPageDTO<>(
                page.content().stream()
                        .map(c -> listed(c, stored.getOrDefault(c.caseRef(), List.of()), versions, account, notes))
                        .toList(),
                page.nextCursor());
    }

    Map<Long, Version> versions(long ws, List<Expectations.Expectation> stored) {
        var ids = stored.stream()
                .map(Expectations.Expectation::decidedAtVersionId)
                .collect(Collectors.toSet());
        return ids.isEmpty() ? Map.of() : practices.versions(ws, ids);
    }

    static ExpectationDTO shown(Expectations.Expectation e, Map<Long, Version> versions, long account) {
        var version = versions.get(e.decidedAtVersionId());
        var key = e.key();
        return new ExpectationDTO(
                version == null ? "" : version.key(),
                Long.toString(e.decidedAtVersionId()),
                version == null ? 0 : version.number(),
                key.aboutAccountId() == null || key.aboutRole() == null
                        ? null
                        : new AboutDTO(Long.toString(key.aboutAccountId()), key.aboutRole()),
                e.expected(),
                e.why(),
                e.revision(),
                Objects.equals(e.changedBy(), account),
                e.changedAt());
    }

    public TestCaseDTO saveTestCase(long ws, SaveCaseRequestDTO body) {
        long account = owner(ws);
        var trial = body.trial();
        var chosen = trial.practiceVersionId();
        Long versionId = chosen == null ? null : Long.valueOf(chosen);
        var version = versionId == null
                ? null
                : practices.versions(ws, Set.of(versionId)).get(versionId);
        if (chosen != null
                && (version == null
                        || version.type() != LearningType.PRACTICE
                        || version.state() != LearningState.ACTIVE
                        || !version.key().equals(trial.practiceSlug())))
            throw new EntityNotFoundException("We could not find this version of the practice.");
        var saved = work.saveCase(ws, body);
        if (version != null) {
            expectations.write(
                    ws,
                    account,
                    new Expectations.Key(saved.caseRef(), version.entryId(), null, null),
                    new Expectations.Answer(version.id(), null, "", 0));
        }
        var stored = expectations.ofCases(ws, List.of(saved.caseRef())).getOrDefault(saved.caseRef(), List.of());
        return listed(saved, stored, versions(ws, stored), account, true);
    }

    private static TestCaseDTO listed(
            SavedCaseDTO c,
            List<Expectations.Expectation> stored,
            Map<Long, Version> versions,
            long account,
            boolean notes) {
        return new TestCaseDTO(
                c.caseRef(),
                c.itemId(),
                c.reference(),
                c.itemVersion(),
                c.capturedAt(),
                c.expiresAt(),
                c.limitations(),
                notes ? c.note() : null,
                notes ? c.noteEditedAt() : null,
                notes ? null : "Your client needs practices:write to read private notes.",
                stored.stream().map(e -> shown(e, versions, account)).toList());
    }

    public void deleteTestCase(long ws, UUID id) {
        owner(ws);
        cases.delete(PersonAct.fromPrincipal(), ws, id);
    }
}
