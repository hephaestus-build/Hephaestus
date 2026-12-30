package de.tum.cit.aet.hephaestus.mentor.memory;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.PortableField;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.DataOwner.Section;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasesColumns;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExportSources;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataErasureAudit;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredRecordDeletions;
import de.tum.cit.aet.hephaestus.mentor.export.MentorAccountErasure;
import de.tum.cit.aet.hephaestus.mentor.export.MentorContent;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@ErasesColumns("mentor_profile.account_id")
@RequiredArgsConstructor
@Transactional
public class MentorProfiles implements MentorAccountErasure, RestoredRecordDeletions, MentorContent {
    private final MentorProfileRepository profiles;
    private final ExportSources exports;
    private final OwnerScope owners;
    private final Removals removals;
    private final PrivacyJournal journal;
    private final PersonDataErasureAudit audit;

    public MentorProfileDTO read() {
        return view(owners.fromPrincipal(PersonAct.fromPrincipal()));
    }

    public MentorProfileDTO forSession(long account) {
        owners.ofJob(account);
        return view(account);
    }

    private MentorProfileDTO view(long account) {
        return profiles.findById(account).map(MentorProfile::view).orElseGet(MentorProfileDTO::empty);
    }

    private MentorProfile lock(String revision) {
        long account = owners.fromPrincipal(PersonAct.fromPrincipal());
        if (!removals.holdForAccount(account, Removals.AccountWrite.RECORD))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        profiles.lockOwner(account);
        var profile = profiles.findById(account).orElseGet(() -> new MentorProfile(account));
        if (!profile.view().revision().equals(revision))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Your profile changed. Open it again before you save.");
        exports.changed(account);
        return profile;
    }

    public MentorProfileDTO save(MentorProfileDTO value) {
        var profile = lock(value.revision());
        profile.update(value);
        return profiles.saveAndFlush(profile).view();
    }

    public MentorProfileDTO clear(String revision) {
        var profile = lock(revision);
        if (!revision.equals("0")) {
            profiles.delete(profile);
            var id = profile.recordId();
            journal.record(id, PrivacyJournalKind.RECORD_DELETED, Map.of("recordId", id));
            audit.requestedByOwner(PersonAct.fromPrincipal().requireSelf());
        }
        return MentorProfileDTO.empty();
    }

    @Override
    public List<Section> sections(long accountId, ObjectMapper mapper) {
        var current = view(accountId);
        return List.of(new Section(
                PortableField.MENTOR_PROFILE,
                current.revision().equals("0") ? mapper.nullNode() : mapper.valueToTree(current)));
    }

    @Override
    public void eraseAccount(long accountId) {
        owners.ofJob(accountId);
        profiles.lockOwner(accountId);
        exports.changed(accountId);
        profiles.deleteById(accountId);
    }

    @Override
    public void deleteAgain(long accountId, Set<UUID> recordIds) {
        owners.ofJob(accountId);
        profiles.lockOwner(accountId);
        profiles.findById(accountId)
                .filter(profile -> recordIds.contains(profile.recordId()))
                .ifPresent(profile -> {
                    exports.changed(accountId);
                    profiles.delete(profile);
                });
    }
}
