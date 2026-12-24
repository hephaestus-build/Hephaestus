package de.tum.cit.aet.hephaestus.mentor.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMembershipWorkspaces;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceIdentityContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ProviderPersonLookup;
import de.tum.cit.aet.hephaestus.mentor.adapter.CopiedIdentityMatch;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Pattern;
import org.springframework.jdbc.support.SqlArrayValue;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * The parameters that a copying store binds beyond those of every store. {@code :copies} holds the person's exact
 * provider identities that {@link CopiedIdentityMatch} compares. {@code :activeWorkspaces} holds the workspaces where
 * the person has a membership, also one that they left, and the workspaces that hold an item of their sources. Each
 * source owner declares the item kinds of its sources. {@code :names} holds a pattern for each login and display name
 * of the person, which finds that name as a word in the text of a JSON row.
 */
@Component
@ConditionalOnServerRole
public class PersonBindings {
    private static final Pattern METACHARACTER = Pattern.compile("[\\\\^$.|?*+()\\[\\]{}]");

    private final PersonIdentityResolver identities;
    private final AccountMembershipWorkspaces memberships;
    private final ItemIndexService items;
    private final List<PersonSourceIdentityContributor> sources;
    private final List<ProviderPersonLookup> people;

    public PersonBindings(
            PersonIdentityResolver identities,
            AccountMembershipWorkspaces memberships,
            ItemIndexService items,
            List<PersonSourceIdentityContributor> sources,
            List<ProviderPersonLookup> people) {
        this.identities = identities;
        this.memberships = memberships;
        this.items = items;
        this.sources = List.copyOf(sources);
        this.people = List.copyOf(people);
    }

    PersonIdentityResolver identities() {
        return identities;
    }

    Map<String, Object> of(PersonScope person, ObjectMapper mapper) {
        var bindings = new HashMap<>(JdbcPersonDataStore.parameters(person, mapper));
        bindings.put(
                "copies",
                mapper.writeValueAsString(CapturedPersonDataContributor.copiedIdentities(person, identities)));
        bindings.put(
                "activeWorkspaces",
                new SqlArrayValue("bigint", activeWorkspaces(person).toArray()));
        bindings.put(
                "names",
                new SqlArrayValue(
                        "text",
                        people.stream()
                                .flatMap(lookup -> lookup.names(person.userIds()).stream())
                                .map(name -> asWord(name, mapper))
                                .toArray()));
        return bindings;
    }

    private static String asWord(String name, ObjectMapper mapper) {
        String quoted = mapper.writeValueAsString(name);
        String inJson = quoted.substring(1, quoted.length() - 1);
        return "(^|[^[:alnum:]_])" + METACHARACTER.matcher(inJson).replaceAll("\\\\$0") + "($|[^[:alnum:]_])";
    }

    private List<Long> activeWorkspaces(PersonScope person) {
        var workspaces = new TreeSet<Long>();
        Long account = person.accountId();
        if (account != null) workspaces.addAll(memberships.membershipWorkspaceIds(account));
        for (var source : sources)
            workspaces.addAll(items.workspacesWithSources(source.itemKinds(), sourceIds(source.scope(), person)));
        return List.copyOf(workspaces);
    }

    private static List<Long> sourceIds(PersonSourceScope scope, PersonScope person) {
        return switch (scope) {
            case SCM_SOURCES -> person.scmArtifactIds();
            case CONVERSATIONS -> person.conversationIds();
            case DOCUMENTS -> person.outlineDocumentIds();
            // The team keeps its work after an erasure, so a person's scope names no team item.
            case TEAM_ITEMS -> List.of();
        };
    }
}
