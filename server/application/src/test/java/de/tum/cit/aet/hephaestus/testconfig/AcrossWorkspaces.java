package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyBypass;
import java.util.function.Supplier;

/** Lets a test check or empty the rows of a tool, which belong to no single workspace. */
public final class AcrossWorkspaces {
    private AcrossWorkspaces() {}

    public static <T> T read(Supplier<T> rows) {
        try (var ignored = TenancyBypass.open("a test checks the rows of every workspace")) {
            return rows.get();
        }
    }

    public static void run(Runnable change) {
        try (var ignored = TenancyBypass.open("a test changes the rows of every workspace")) {
            change.run();
        }
    }
}
