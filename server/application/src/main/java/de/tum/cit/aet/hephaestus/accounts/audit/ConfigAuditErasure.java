package de.tum.cit.aet.hephaestus.accounts.audit;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.AuditErasure;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class ConfigAuditErasure implements AuditErasure {
    private final ConfigAuditScopes scopes;
    private final AuditErasureRepository repository;

    @Override
    public List<Long> findActors(Long[] accountIds) {
        var actors = new TreeSet<Long>();
        scopes.visit(workspace -> actors.addAll(repository.findActors(workspace, accountIds)));
        return List.copyOf(actors);
    }

    @Override
    public List<Long> findRoleSubjects(Long[] accountIds) {
        var subjects = new TreeSet<Long>();
        scopes.visit(workspace -> subjects.addAll(repository.findRoleSubjects(workspace, accountIds)));
        return List.copyOf(subjects);
    }

    @Override
    public int unlinkConfigAuditEvents(Long accountId) {
        int[] unlinked = {0};
        scopes.visit(workspace -> unlinked[0] += repository.unlinkConfigAuditEvents(workspace, accountId));
        return unlinked[0];
    }

    @Override
    public int eraseRoleSubject(Long accountId) {
        int[] erased = {0};
        scopes.visit(workspace -> erased[0] += repository.eraseRoleSubject(workspace, accountId));
        return erased[0];
    }
}
