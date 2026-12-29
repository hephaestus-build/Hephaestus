DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM event_publication
        WHERE id = '2d4d62a0-2531-4124-b8a0-ccec54c39aa2'
          AND listener_id = 'de.tum.cit.aet.hephaestus.reviews.review.ReviewedItemListener.onReviewCompleted(de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompleted)'
          AND event_type = 'de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompleted'
          AND completion_date IS NULL AND status = 'FAILED' AND completion_attempts = 2) THEN
        RAISE EXCEPTION 'The waiting review must reach the new listener with its retry state intact.';
    END IF;
    IF NOT EXISTS (SELECT FROM event_publication
        WHERE id = '22ec8c67-0c10-4be7-93fa-a1d379d19e0b'
          AND completion_date IS NOT NULL AND status = 'COMPLETED' AND completion_attempts = 2
          AND listener_id = 'de.tum.cit.aet.hephaestus.mentor.slack.item.SlackThreadEventScheduler.onReviewCompleted(de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompleted)') THEN
        RAISE EXCEPTION 'The completed review must stay complete.';
    END IF;
END $$;
