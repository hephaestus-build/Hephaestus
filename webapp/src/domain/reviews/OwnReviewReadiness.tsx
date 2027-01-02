import { CircleSlashIcon, MessageSquareTextIcon } from "lucide-react";

import type { MemberReviewReadiness } from "@/api/types.gen";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { useWorkOptions } from "@/domain/items/work-options";

import { blockedReview, type OwnReviewLinks } from "./own-review-blockers";
import { reviewEventPhrases } from "./review-event-defs";

export interface OwnReviewReadinessProps extends OwnReviewLinks {
	workspaceName: string;
	/** What can start a review of the reader's work, and what prevents it. */
	readiness: MemberReviewReadiness;
	/** Whether the page already shows something that a review said about the reader's work. */
	reviewed: boolean;
}

/**
 * Why no review of the reader's work starts, and what the reader can do about it. Before the first
 * review, it says what starts one. A reader whose work is reviewed without a request sees nothing.
 */
export function OwnReviewReadiness({
	workspaceName,
	readiness: { blocker, events },
	reviewed,
	...links
}: OwnReviewReadinessProps) {
	const options = useWorkOptions();
	// A request starts a review here, so this is no fault to report beside reviews that ran.
	const nothingToSay = reviewed && (blocker === null || blocker === "ON_REQUEST_ONLY");
	if (nothingToSay || blocker === "PERSON_ERASED") {
		return null;
	}
	if (blocker !== null) {
		const { title, description, notes, action } = blockedReview(blocker, workspaceName, links);
		return (
			<Alert>
				<CircleSlashIcon />
				<AlertTitle>{title}</AlertTitle>
				<AlertDescription>
					<div className="flex flex-col items-start gap-2">
						<p>{description}</p>
						{notes}
						{action}
					</div>
				</AlertDescription>
			</Alert>
		);
	}
	const phrases = reviewEventPhrases(events, options);
	return (
		<Alert>
			<MessageSquareTextIcon />
			<AlertTitle>No review of your work yet</AlertTitle>
			<AlertDescription>
				{phrases.length > 0 && (
					<>
						<p>A review of your work can start when:</p>
						<ul className="mt-1 list-disc space-y-0.5 ps-5">
							{phrases.map((phrase) => (
								<li key={phrase}>{phrase}</li>
							))}
						</ul>
					</>
				)}
				<p className="mt-1">It also depends on the settings of {workspaceName}.</p>
			</AlertDescription>
		</Alert>
	);
}
