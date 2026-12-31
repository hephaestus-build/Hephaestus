package de.tum.cit.aet.hephaestus.work.activity.overview;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.activity.overview.WorkItemRowRepository.Admitted;
import de.tum.cit.aet.hephaestus.work.people.PersonKeys;
import de.tum.cit.aet.hephaestus.work.scm.workspace.place.ScmPlaces;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader.Person;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Source;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The people behind the stored users of source-control work, as one reader may see them. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class WorkItemPeople {
    private static final Pattern MEMBER = Pattern.compile("member[.]([1-9][0-9]{0,17})");
    private static final Pattern ACCOUNT = Pattern.compile("[a-z]+[.]account[.]([1-9][0-9]{0,17})");

    private final ScmPlaces accounts;
    private final PersonKeys keys;

    /**
     * The stored users that these keys name. A name can be hidden or unlinked at any time, so the snapshot that selects
     * the work also decides whose accounts a key names. The key only proposes them.
     */
    Set<Long> users(Admitted reader, Set<String> asked) {
        var proposed = new HashSet<>(accounts.linked(reader.workspaceId(), numbers(MEMBER, asked)));
        proposed.addAll(numbers(ACCOUNT, asked));
        return keysOf(reader, of(reader, proposed)).entrySet().stream()
                .filter(entry -> asked.contains(entry.getValue()))
                .map(Map.Entry::getKey)
                .collect(Collectors.toSet());
    }

    private static Set<Long> numbers(Pattern form, Set<String> keys) {
        return keys.stream()
                .map(form::matcher)
                .filter(Matcher::matches)
                .map(key -> Long.valueOf(key.group(1)))
                .collect(Collectors.toSet());
    }

    /** The stored users that the reader linked. */
    Set<Long> own(Admitted reader) {
        return accounts.linked(reader.workspaceId(), Set.of(reader.accountId()));
    }

    /** The accounts behind these users for their keys and facts, which are the same on each connection. */
    Map<Long, Person> of(Admitted reader, Set<Long> users) {
        return anyConnection(byConnection(
                reader,
                reader.grants().keySet().stream()
                        .map(Source::connectionId)
                        .distinct()
                        .collect(Collectors.toMap(Function.identity(), ignored -> users))));
    }

    Map<Long, Map<Long, Person>> byConnection(Admitted reader, Map<Long, Set<Long>> users) {
        return accounts.accounts(reader.workspaceId(), reader.accountId(), users);
    }

    static Map<Long, Person> anyConnection(Map<Long, Map<Long, Person>> byConnection) {
        var result = new HashMap<Long, Person>();
        byConnection.values().forEach(result::putAll);
        return result;
    }

    /** The key of each user whom the reader may see. */
    Map<Long, String> keysOf(Admitted reader, Map<Long, Person> people) {
        var standing = keys.standing(reader.workspaceId(), people.values(), reader.accountId());
        var result = new HashMap<Long, String>();
        people.forEach((user, account) -> {
            var key = standing.key(account);
            if (key != null) result.put(user, key);
        });
        return result;
    }
}
