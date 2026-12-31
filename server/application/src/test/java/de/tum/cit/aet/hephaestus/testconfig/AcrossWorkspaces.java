package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyBypass;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/** Lets a test check or empty the rows of a tool, which belong to no single workspace. */
public final class AcrossWorkspaces {
    private static final String REASON = "a test checks or empties the rows of every workspace";

    private AcrossWorkspaces() {}

    public static <T> List<T> all(JpaRepository<T, ?> rows) {
        try (var _ = TenancyBypass.open(REASON)) {
            return rows.findAll();
        }
    }

    public static long count(JpaRepository<?, ?> rows) {
        try (var _ = TenancyBypass.open(REASON)) {
            return rows.count();
        }
    }

    public static void deleteAll(JpaRepository<?, ?> rows) {
        try (var _ = TenancyBypass.open(REASON)) {
            rows.deleteAll();
        }
    }
}
