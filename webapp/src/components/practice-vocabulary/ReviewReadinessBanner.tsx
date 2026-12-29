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

/** Shows whether reviews can start and where a workspace admin can resolve a problem. */
export function ReviewReadinessBanner({
	readiness,
	workspaceSlug,
	inReviewSettings = false,
}: ReviewReadinessBannerProps) {
	const tone = reviewReadinessTone(readiness);
	const { label, icon: ToneIcon, badgeVariant } = REVIEW_READINESS_DEFS[tone];

	if (inReviewSettings && tone === "ready") {
		return (
			<p
				role="note"
				aria-label="Practice review readiness"
				className="flex items-center gap-2 text-sm text-muted-foreground"
			>
				<ToneIcon className="size-4" aria-hidden />
				{label}
				<span className="sr-only">{reviewReadinessDescription(readiness)}</span>
			</p>
		);
	}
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
								to="/w/$workspaceSlug/models"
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
