package de.tum.cit.aet.hephaestus.context.queries.activity.adapter;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.spi.ActivityScmFacts;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.workspace.place.ScmPlaces;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.AccountSettings;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.context.queries.activity.PersonSettings;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The accounts of the source-control tools. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ScmAccountSettings implements AccountSettings {
    private final PersonSettings personSettings;
    private final ActivityScmFacts scm;
    private final ScmReferences references;
    private final List<ScmManifest> manifests;

    @Override
    @Transactional(readOnly = true)
    public Set<String> automatedAccounts(long workspaceId) {
        var kinds = references.page(workspaceId).kinds();
        return scm.users(personSettings.automated(workspaceId)).stream()
                .flatMap(user -> Stream.ofNullable(kinds.get(user.getServerId()))
                        .map(kind -> PlaceReader.key(kind, ScmPlaces.ACCOUNT, user.getId())))
                .collect(Collectors.toSet());
    }

    @Override
    public boolean markAutomated(long workspaceId, String accountKey, boolean automated) {
        var user = userId(accountKey);
        user.ifPresent(id -> personSettings.markAutomated(workspaceId, id, automated));
        return user.isPresent();
    }

    @Override
    public boolean hideAccount(long workspaceId, String accountKey, boolean hidden) {
        var user = userId(accountKey);
        user.ifPresent(id -> personSettings.hide(workspaceId, id, hidden));
        return user.isPresent();
    }

    @Override
    public void showPerson(long workspaceId, long accountId) {
        personSettings.show(workspaceId, accountId);
    }

    /** Empty for a linked account that the mirror does not hold, because its key carries no mirrored account. */
    private Optional<Long> userId(String accountKey) {
        for (var manifest : manifests) {
            var prefix = PlaceReader.key(manifest.kind(), ScmPlaces.ACCOUNT, "");
            if (accountKey.startsWith(prefix)
                    && accountKey.substring(prefix.length()).matches("[1-9][0-9]{0,17}"))
                return Optional.of(Long.parseLong(accountKey.substring(prefix.length())));
        }
        return Optional.empty();
    }
}
