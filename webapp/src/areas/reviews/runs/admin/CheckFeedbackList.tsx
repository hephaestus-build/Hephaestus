import type { ReviewBoundFeedback } from "@/api/types.gen";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { deliveryOutcome, withdrawalMark } from "@/domain/feedback/delivery-state-defs";
import { FEEDBACK_DESTINATION_DEFS } from "@/domain/feedback/feedback-destination-defs";
import { formatDate } from "@/lib/dates";

import { feedbackLevel } from "./record-levels";

export interface CheckFeedbackListProps {
	feedback: readonly ReviewBoundFeedback[];
}

/**
 * The feedback written from this check: where each went and how far it got. Each opens its own
 * sheet in this one's place, where its full delivery story and any reason it stopped are; Back
 * returns here.
 */
export function CheckFeedbackList({ feedback }: CheckFeedbackListProps) {
	return (
		<ul aria-label="Feedback written from this check" className="flex min-w-0 flex-col gap-2">
			{feedback.map((entry) => {
				const destination = definitionFor(FEEDBACK_DESTINATION_DEFS, entry.destination).label;
				// The bound record carries no stop reason, so a refined state reads as its base state.
				const facts = { ...entry, stopReason: null };
				const delivery = deliveryOutcome(facts);
				const withdrawal = withdrawalMark(facts);
				return (
					<li key={entry.id} className="flex min-w-0 flex-wrap items-center gap-2 text-sm">
						<DetailStackLink
							entry={feedbackLevel(entry.id)}
							single
							aria-label={
								withdrawal === undefined
									? `${destination}, ${delivery.label}`
									: `${destination}, ${delivery.label}, ${withdrawal.label.toLowerCase()}`
							}
							className="font-medium underline-offset-4 hover:underline"
						>
							{destination}
						</DetailStackLink>
						{withdrawal !== undefined && <StatusBadge def={withdrawal} />}
						{withdrawal !== undefined && entry.state === "DELIVERED" ? (
							<span className="text-xs text-muted-foreground">
								Previously {delivery.label.toLowerCase()}
								{entry.deliveredAt && ` on ${formatDate(entry.deliveredAt)}`}
							</span>
						) : (
							<StatusBadge def={delivery} />
						)}
					</li>
				);
			})}
		</ul>
	);
}
