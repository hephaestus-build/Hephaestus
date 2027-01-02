package de.tum.cit.aet.hephaestus.platform.web.errors;

import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.platform.web.LabelDTO.LabelParamDTO;
import de.tum.cit.aet.hephaestus.platform.web.MentoringCopy;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;

public final class MentoringProblems {

    private MentoringProblems() {}

    public static ProblemDetail changedSinceShown(String what) {
        var type = ProblemType.CHANGED_SINCE_SHOWN;
        String code = "problem." + type.slug();
        var params = Map.of("what", new LabelParamDTO("value", what, null, null, null));
        var label = new LabelDTO(code, params, MentoringCopy.text(code));
        var problem = type.labelledProblem(HttpStatus.CONFLICT, HttpStatus.CONFLICT.getReasonPhrase(), label);
        problem.setProperty("what", what);
        return problem;
    }
}
