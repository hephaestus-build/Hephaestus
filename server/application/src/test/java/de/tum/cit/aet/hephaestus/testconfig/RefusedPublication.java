package de.tum.cit.aet.hephaestus.testconfig;

import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;

/** While it is open, the database refuses to register events of one type, as if the server stopped at that point. */
public final class RefusedPublication implements AutoCloseable {
    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();
    private final String name = "test_refuse_" + UUID.randomUUID().toString().replace("-", "");

    public RefusedPublication(Class<?> event) {
        owner.execute("CREATE FUNCTION public." + name
                + "() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN RAISE EXCEPTION 'refused by a test'; END $$");
        owner.execute("CREATE TRIGGER " + name + " BEFORE INSERT ON public.event_publication FOR EACH ROW"
                + " WHEN (NEW.event_type = '" + event.getName() + "') EXECUTE FUNCTION public." + name + "()");
    }

    @Override
    public void close() {
        owner.execute("DROP TRIGGER " + name + " ON public.event_publication");
        owner.execute("DROP FUNCTION public." + name + "()");
    }
}
