import { Link } from "@tanstack/react-router";
import { InlineLink } from "@/components/ui/inline-link";

import type { BadgeVariant } from "@/components/patterns/status/status-def";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";

import {
	REVIEW_READINESS_DEFS,
	type ReviewReadinessState,
	reviewReadinessDescription,
	reviewReadinessTone,
} from "./review-readiness";

// Badge and alert primitives use different tone sets.
const ALERT_VARIANTS: Record<BadgeVariant, "default" | "destructive" | "success" | "warning"> = {
	default: "default",
	secondary: "default",
	outline: "default",
	destructive: "destructive",
	success: "success",
	warning: "warning",
};

export interface ReviewReadinessBannerProps {
	readiness: ReviewReadinessState;
	workspaceSlug: string;
	/** Hide the link to Review settings when this banner appears there. */
	inReviewSettings?: boolean;
}

/**
 * A notice on whether reviews can start in this workspace, with the place where an admin resolves the problem.
 *
 * **Use it** at the top of the admin pages on practice reviews and in Review settings.
 * **Not for** feedback that is stopped or off: use `FeedbackSendingStatus`. Not for a failed request: use `QueryErrorAlert`.
 *
 * It has one title and one sentence for each state: ready, checking, cannot be confirmed, no model ready
 * and off. It shows the ready state too, so a page that wants silence then leaves the banner out. In
 * Review settings, pass `inReviewSettings` to leave out the link to that page.
 */
export function ReviewReadinessBanner({
	readiness,
	workspaceSlug,
	inReviewSettings = false,
}: ReviewReadinessBannerProps) {
	const tone = reviewReadinessTone(readiness);
	const { label, icon: ToneIcon, badgeVariant } = REVIEW_READINESS_DEFS[tone];

	return (
		<Alert
			variant={ALERT_VARIANTS[badgeVariant]}
			role="note"
			aria-label="Practice review readiness"
		>
			<ToneIcon />
			<AlertTitle>{label}</AlertTitle>
			<AlertDescription>
				<p>{reviewReadinessDescription(readiness)}</p>
				{tone === "off" && !inReviewSettings && (
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/admin/practices/review"
								params={{ workspaceSlug }}
								search={{ section: "automated-review" }}
							/>
						}
					>
						Open Automated review
					</InlineLink>
				)}
				{(tone === "blocked" || tone === "unconfirmed") && (
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/admin/models"
								params={{ workspaceSlug }}
								search={{ purpose: "PRACTICE_REVIEW" }}
							/>
						}
					>
						Open AI models
					</InlineLink>
				)}
			</AlertDescription>
		</Alert>
	);
}
