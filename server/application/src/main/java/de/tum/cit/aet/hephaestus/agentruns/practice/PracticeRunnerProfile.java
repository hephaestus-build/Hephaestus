package de.tum.cit.aet.hephaestus.agentruns.practice;

import de.tum.cit.aet.hephaestus.agentruns.runtime.PiRunnerProfile;
import java.util.List;
import java.util.Map;
import org.springframework.modulith.NamedInterface;

@NamedInterface(name = "sandbox", propagate = false)
public final class PracticeRunnerProfile implements PiRunnerProfile {

    public static final String SCRIPT = "review-kind.js";
    public static final int HEAP_MIB = 256;

    @Override
    public String runnerScript() {
        return SCRIPT;
    }

    @Override
    public Map<String, String> additionalEnv() {
        return Map.of();
    }

    @Override
    public List<String> setupCommands() {
        return List.of();
    }
}
