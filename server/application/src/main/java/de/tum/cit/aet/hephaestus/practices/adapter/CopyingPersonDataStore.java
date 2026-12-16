package de.tum.cit.aet.hephaestus.practices.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonScope;
import java.util.HashMap;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * A store whose predicate also finds the rows that copied the person's words. It binds the parameters of every store
 * and {@code :copies}, the person's exact provider identities that {@link CopiedIdentityMatch} compares.
 */
class CopyingPersonDataStore extends JdbcPersonDataStore {
    private final ObjectMapper mapper;
    private final PersonIdentityResolver identities;

    CopyingPersonDataStore(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            PersonIdentityResolver identities,
            String store,
            String table,
            String predicate,
            String columns,
            String keys,
            String redaction,
            int order) {
        super(jdbc, mapper, store, table, predicate, columns, keys, redaction, order);
        this.mapper = mapper;
        this.identities = identities;
    }

    @Override
    public PersonDataSelection select(PersonScope scope) {
        return selectUsing(bindings(scope));
    }

    final Map<String, Object> bindings(PersonScope scope) {
        return bindings(scope, mapper, identities);
    }

    static Map<String, Object> bindings(PersonScope scope, ObjectMapper mapper, PersonIdentityResolver identities) {
        var bindings = new HashMap<>(parameters(scope, mapper));
        bindings.put(
                "copies", mapper.writeValueAsString(CapturedPersonDataContributor.copiedIdentities(scope, identities)));
        return bindings;
    }
}
