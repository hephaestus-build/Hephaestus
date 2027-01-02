import type { ReviewTraceFeedbackOnWork } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { InlineLink } from "@/components/ui/inline-link";
import { DELIVERY_STATE_DEFS } from "@/domain/feedback/delivery-state-defs";
import {
	isPartialDelivery,
	OWN_DELIVERY_STATE_DEFS,
} from "@/domain/feedback/own-delivery-state-defs";
import { ProviderLink } from "@/domain/items/ProviderLink";
import { address } from "@/lib/external-address";

import { feedbackLevel } from "./review-levels";
import type { TracedCheck } from "./review-practices";
import { ReviewRecordLink } from "./ReviewRecordLink";

export type PracticeFeedbackProps = Pick<TracedCheck, "onWork" | "onPracticePage">;

/** The feedback that rests on one check, in the row of its practice: the way to each piece and its comments. */
export function PracticeFeedback({ onWork, onPracticePage }: PracticeFeedbackProps) {
	return (
		<>
			{onWork.map((feedback) => {
				const posted = [
					...new Set(
						feedback.comments.flatMap(({ state, url }) =>
							state === "POSTED" ? (address(url ?? undefined)?.href ?? []) : [],
						),
					),
				];
				return (
					<span key={feedback.id} className="flex flex-wrap gap-x-3 text-xs text-muted-foreground">
						<InlineLink render={<ReviewRecordLink entry={feedbackLevel(feedback.id)} />}>
							Feedback on the work: {deliveryLabel(feedback).toLowerCase()}
						</InlineLink>
						{posted.map((href, index) => (
							<ProviderLink key={href} href={href}>
								{posted.length === 1 ? "Comment" : `Comment ${index + 1}`}
							</ProviderLink>
						))}
						{posted.length === 0 &&
							feedback.comments.some((comment) => comment.state === "REMOVED") && (
								<span>Comment removed</span>
							)}
					</span>
				);
			})}
			{onPracticePage && (
				<span className="block text-xs text-muted-foreground">
					Feedback prepared for the practice page
				</span>
			)}
		</>
	);
}

function deliveryLabel({ state, deliveredAt }: ReviewTraceFeedbackOnWork): string {
	const partial = isPartialDelivery({ destination: "ON_WORK", state, deliveredAt });
	return definitionFor(partial ? OWN_DELIVERY_STATE_DEFS : DELIVERY_STATE_DEFS, state).label;
}
