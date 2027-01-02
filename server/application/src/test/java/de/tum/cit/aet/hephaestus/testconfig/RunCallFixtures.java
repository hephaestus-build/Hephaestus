package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.reviews.history.ReviewSummaryQueryService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.aopalliance.intercept.MethodInterceptor;
import org.springframework.aop.framework.Advised;
import org.springframework.boot.test.context.TestComponent;

/** A stored model call and the point at which its trial has passed the access check. */
@TestComponent
@RequiredArgsConstructor
public final class RunCallFixtures {
    private final ReviewSummaryQueryService reviews;

    /** Change the caller's access after the trial has opened, before its call is read. */
    public void duringTrialRead(Runnable changeAccess, Runnable read) {
        MethodInterceptor afterAccess = invocation -> {
            var result = invocation.proceed();
            if (invocation.getMethod().getName().equals("requireForTrialReader")) changeAccess.run();
            return result;
        };
        var proxy = (Advised) reviews;
        proxy.addAdvice(0, afterAccess);
        try {
            read.run();
        } finally {
            proxy.removeAdvice(afterAccess);
        }
    }

    /**
     * Stores an ended run of the review with one answered call, and returns the ID of the call. The step of the call has
     * the name {@code step}. The run keeps no text.
     */
    public static UUID answered(long workspace, UUID review, String step) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        var run = UUID.randomUUID();
        var call = UUID.randomUUID();
        var key = "call-" + call;
        owner.update("""
                INSERT INTO review_assignment(workspace_id,review_id,run_id,workflow_version,dependencies,
                    queued_at,ended_at,last_position)
                VALUES (?,?,?,'{}','[]',now(),now(),1)
                """, workspace, review, run);
        owner.update("""
                INSERT INTO run_event(workspace_id,run_id,position,digest,event)
                VALUES (?,?,1,repeat('a',64),jsonb_build_object('kind','progress','progress',jsonb_build_object(
                    'node',CAST(? AS text),'calls',jsonb_build_array(CAST(? AS text)),
                    'detail',jsonb_build_object('id',repeat('b',64),'digest',repeat('a',64)))))
                """, workspace, run, step, key);
        owner.update("""
                INSERT INTO llm_usage_event(id,organization_id,workspace_id,job_type,source_type,source_id,review_id,model_kind,model,
                    started_at,dispatched_at,ended_at,occurred_at,runtime_call,runtime_attempt)
                VALUES (?,(SELECT organization_id FROM workspace WHERE id=?),?,'RUNTIME_REVIEW','REVIEW_JOB',?,?,'CHAT','test-model',now(),now(),now(),now(),?,
                    '{"end":"usable"}')
                """, call, workspace, workspace, run, review, key);
        return call;
    }
}
