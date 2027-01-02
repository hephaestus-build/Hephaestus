package de.tum.cit.aet.hephaestus.plans.programs;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountSummaryQuery;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramDTO.ProgramPersonDTO;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramPerson.Role;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramPersonRepository.Named;
import de.tum.cit.aet.hephaestus.plans.programs.ProgramVersionRepository.StepName;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** What the admins of a workspace read of its programs: the drafts, the versions and the people beside them. */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
@Transactional
public class ProgramReads {
    private final ProgramRepository programs;
    private final ProgramVersionRepository versions;
    private final ProgramPersonRepository people;
    private final ProgramDocuments documents;
    private final ProgramValidation validation;
    private final AccountSummaryQuery accounts;
    private final OwnerScope owners;

    /** The programs, the one changed last first. */
    @Transactional(readOnly = true)
    public List<ProgramSummaryDTO> list(long workspaceId) {
        owners.ofWorkspaceJob(workspaceId);
        var publishedOnce = Set.copyOf(versions.findProgramsWithAVersion(workspaceId));
        return programs.findByWorkspaceIdOrderByUpdatedAtDescIdAsc(workspaceId).stream()
                .map(program -> new ProgramSummaryDTO(
                        program.getId(),
                        documents.read(program.getDraft()).name(),
                        status(program, publishedOnce.contains(program.getId())),
                        program.getAudience(),
                        program.getUpdatedAt()))
                .toList();
    }

    @Transactional(readOnly = true)
    public ProgramDTO get(long workspaceId, UUID programId) {
        return describe(find(workspaceId, programId));
    }

    @Transactional(readOnly = true)
    public ProgramPreviewDTO preview(long workspaceId, UUID programId) {
        var program = find(workspaceId, programId);
        var draft = documents.read(program.getDraft());
        var problems = problems(program, draft);
        return new ProgramPreviewDTO(
                program.getRevision(), problems, problems.isEmpty() ? ProgramPreview.of(draft) : List.of());
    }

    /** The published versions, the newest first. */
    @Transactional(readOnly = true)
    public List<ProgramVersionSummaryDTO> versions(long workspaceId, UUID programId) {
        find(workspaceId, programId);
        var published = versions.findPublished(workspaceId, programId);
        var authors = accounts.findAllByIds(published.stream()
                .map(ProgramVersionRepository.Published::authorId)
                .filter(Objects::nonNull)
                .collect(Collectors.toSet()));
        return published.stream()
                .map(version -> new ProgramVersionSummaryDTO(
                        version.number(), version.publishedAt(), person(authors, version.authorId())))
                .toList();
    }

    @Transactional(readOnly = true)
    public ProgramVersionDTO version(long workspaceId, UUID programId, int number) {
        owners.ofWorkspaceJob(workspaceId);
        return versions.findByWorkspaceIdAndIdProgramIdAndIdNumber(workspaceId, programId, number)
                .map(version -> new ProgramVersionDTO(
                        version.getId().number(),
                        version.getPublishedAt(),
                        person(
                                accounts.findAllByIds(
                                        Stream.ofNullable(version.getAuthorId()).collect(Collectors.toSet())),
                                version.getAuthorId()),
                        documents.read(version.getDocument())))
                .orElseThrow(ProgramReads::notFound);
    }

    private Program find(long workspaceId, UUID programId) {
        owners.ofWorkspaceJob(workspaceId);
        return programs.findByWorkspaceIdAndId(workspaceId, programId).orElseThrow(ProgramReads::notFound);
    }

    /** Describes the program as the caller's transaction sees it, so the answer to a change shows that change. */
    public ProgramDTO describe(Program program) {
        var draft = documents.read(program.getDraft());
        var newest = versions.findFirstByWorkspaceIdAndIdProgramIdOrderByIdNumberDesc(
                        program.getWorkspaceId(), program.getId())
                .orElse(null);
        var rows = people.findOfProgram(program.getWorkspaceId(), program.getId());
        var published = versions.findPublished(program.getWorkspaceId(), program.getId()).stream()
                .filter(version -> Integer.valueOf(version.number()).equals(program.getPublishedVersion()))
                .findFirst();
        return new ProgramDTO(
                program.getId(),
                program.getRevision(),
                draft,
                problems(program, draft),
                status(program, newest != null),
                program.getPublishedVersion(),
                published.map(ProgramVersionRepository.Published::publishedAt).orElse(null),
                persons(rows, Role.PUBLISHER).stream().findFirst().orElse(null),
                newest == null || !documents.read(newest.getDocument()).equals(draft),
                program.getAudience(),
                persons(rows, Role.AUDIENCE),
                persons(rows, Role.CONTACT).stream().findFirst().orElse(null));
    }

    /** By name. A person whose erasure runs is left out: nobody may name them. */
    private List<ProgramPersonDTO> persons(List<Named> rows, Role role) {
        return accounts.findAllByIds(named(rows, role)).values().stream()
                .sorted(Comparator.comparing(AccountSummaryQuery.AccountSummary::displayName)
                        .thenComparingLong(AccountSummaryQuery.AccountSummary::id))
                .map(account -> new ProgramPersonDTO(Long.toString(account.id()), account.displayName()))
                .toList();
    }

    private static @Nullable ProgramPersonDTO person(
            Map<Long, AccountSummaryQuery.AccountSummary> accounts, @Nullable Long id) {
        var account = id == null ? null : accounts.get(id);
        return account == null ? null : new ProgramPersonDTO(Long.toString(account.id()), account.displayName());
    }

    /** What must change in the draft, also compared with every version that people already saw. */
    public List<ProgramValidation.Problem> problems(Program program, ProgramDocument draft) {
        return validation.problems(
                draft,
                versions.findStepNames(program.getWorkspaceId(), program.getId()).stream()
                        .collect(Collectors.toMap(StepName::key, StepName::name)));
    }

    private static ProgramStatus status(Program program, boolean hasVersion) {
        if (program.getPublishedVersion() != null) return ProgramStatus.PUBLISHED;
        return hasVersion ? ProgramStatus.WITHDRAWN : ProgramStatus.DRAFT;
    }

    static Set<Long> named(Collection<Named> rows, Role role) {
        return rows.stream()
                .filter(row -> row.role() == role)
                .map(Named::accountId)
                .collect(Collectors.toSet());
    }

    public static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "This program does not exist.");
    }
}
