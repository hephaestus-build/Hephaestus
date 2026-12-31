package de.tum.cit.aet.hephaestus.mentoring.adapter.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.JdbcPersonDataStore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import java.util.Map;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * A store whose predicate also finds the rows that copied the person's words. It binds the parameters of every store
 * and those of {@link PersonBindings}.
 */
class CopyingPersonDataStore extends JdbcPersonDataStore {
    private final ObjectMapper mapper;
    private final PersonBindings bindings;

    CopyingPersonDataStore(
            NamedParameterJdbcTemplate jdbc,
            ObjectMapper mapper,
            PersonBindings bindings,
            String store,
            String table,
            String predicate,
            String columns,
            String keys,
            String redaction) {
        super(jdbc, mapper, store, table, predicate, columns, keys, redaction);
        this.mapper = mapper;
        this.bindings = bindings;
    }

    @Override
    public PersonDataSelection select(PersonScope scope) {
        return selectUsing(bindings(scope));
    }

    final Map<String, Object> bindings(PersonScope scope) {
        return bindings.of(scope, mapper);
    }
}
