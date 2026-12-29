DO $$
BEGIN
    IF NOT EXISTS (
        SELECT FROM review r
        JOIN review_practice p ON p.workspace_id = r.workspace_id AND p.review_id = r.id
        JOIN review_item i ON i.workspace_id = p.workspace_id AND i.review_id = p.review_id AND i.practice_id = p.practice_id
        WHERE r.workspace_id = 978510 AND r.id = '00000000-0000-4000-8000-000000978514'
          AND r.status = 'CANCELLED' AND r.stop_reason = 'CANCELLED' AND r.completed_at IS NOT NULL
          AND p.practice_id = 978512 AND p.status = 'WITHHELD' AND p.reason = 'CANCELLED'
          AND i.item_id = 978511 AND i.state = 'WITHHELD' AND i.reason = 'CANCELLED' AND i.attempted_at = r.completed_at
          AND NOT jsonb_exists(i.detail, 'withholdingMessage')
          AND i.detail->>'captureStatus' = 'READY'
    ) THEN
        RAISE EXCEPTION 'The upgrade must end the queued item review and withhold its practice and item.';
    END IF;
    IF NOT EXISTS (
        SELECT FROM review WHERE workspace_id = 978510 AND id = '00000000-0000-4000-8000-000000978515'
          AND status = 'COMPLETE' AND stop_reason IS NULL AND completed_at IS NOT NULL
    ) THEN
        RAISE EXCEPTION 'The completed review must stay complete.';
    END IF;
    IF NOT EXISTS (
        SELECT FROM review WHERE workspace_id = 978510 AND id = '00000000-0000-4000-8000-000000978516'
          AND kind = 'TRIAL' AND status = 'CANCELLED' AND stop_reason = 'CANCELLED' AND completed_at IS NOT NULL
    ) THEN
        RAISE EXCEPTION 'The upgrade must end the queued trial without a job.';
    END IF;
END
$$;
