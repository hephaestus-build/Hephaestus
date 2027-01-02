import type { StatusDef } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";

import { StatusTooltip } from "@/domain/learning/StatusTooltip";
import { COMPLETED_WITHOUT_TEXT } from "@/domain/reviews/review-status-defs";

export interface ReviewStatusBadgeProps {
	/** The review status's registry entry: the workspace admin's or the developer's own wording. */
	def: StatusDef;
	/** Why the review stopped, as the server recorded it; said after the status's own sentence. */
	reason?: string;
}

/**
 * The status of a review as a badge with its sentence behind it.
 *
 * **Use it** for a review in a list: the admin's list of reviews and the developer's own.
 * **Not for** another status: use `StatusBadge`. Not for an icon alone: use `StatusIcon`.
 *
 * The badge is a button, so a keyboard reaches the sentence, and hover, focus and a tap open it. `reason`
 * adds why the review stopped, as the server recorded it. `data-tooltip-only` lets a row that is itself a
 * control take the press of a pointer.
 */
export function ReviewStatusBadge({ def, reason }: ReviewStatusBadgeProps) {
	const explained =
		reason === undefined ? def : { ...def, description: `${def.description} ${reason}` };
	return (
		<StatusTooltip
			openOnTap
			def={explained}
			render={
				<StatusBadge
					def={def}
					wrap={def === COMPLETED_WITHOUT_TEXT}
					render={<button type="button" />}
					data-tooltip-only=""
					className="cursor-help"
				/>
			}
		/>
	);
}
