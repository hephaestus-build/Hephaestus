import { PlayIcon } from "lucide-react";

import { Button } from "@/components/ui/button";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { STARTS_REVIEW } from "@/modules/platform/navigation/shared/open-confirmation";

/** Request review's icon, in the footer of a sheet and in the menu of a row. */
export const RequestReviewIcon = PlayIcon;

/** What "Request review" asks about, and whether it can ask now. */
export interface RowReviewRequest {
	/** Starts the review; absent while `blocked` says why it cannot. */
	onRequest?: () => void;
	/** Why no review can be asked for now. */
	blocked?: string;
	/** An ask about this work is in flight. */
	requesting?: boolean;
}

/** Why no review can be asked for, in the words the reader gets. */
export const REQUEST_BLOCKED = {
	active: "A review of this work is already queued or running.",
	kind: "You can request a review only for code changes and issues.",
	repository: "Select Review repository above the list to review a repository again.",
	noWork: "The work is unavailable for another review.",
} as const;

/** What the control says while its ask is in flight, as a member's "Request review" says it. */
export const REQUESTING = "Requesting review…";

export interface RequestReviewActionProps {
	request: RowReviewRequest;
	/** The button's words. */
	label: string;
}

/**
 * Asks for a new review of the work, in the footer of the work and review sheets. A press asks at
 * once, as a member's "Request review" on Activity does: the server refuses a repeat while a review
 * of the work is queued or running, and the answer arrives as a toast or an inline refusal. While a
 * review of the work is queued or running, or the work is of a kind nobody can ask about, it stays
 * in place disabled and says why.
 */
export function RequestReviewAction({ request, label }: RequestReviewActionProps) {
	const { onRequest, blocked, requesting = false } = request;
	const reason = requesting
		? REQUESTING
		: (blocked ?? (onRequest === undefined ? REQUEST_BLOCKED.kind : undefined));
	// One button in every state, so a press that starts the ask keeps the reader's focus on it.
	return (
		<Tooltip disabled={reason === undefined}>
			<TooltipTrigger
				render={
					<Button
						type="button"
						variant="outline"
						pending={requesting}
						disabled={reason !== undefined}
						// Focusable while disabled, so a keyboard reaches the reason too.
						focusableWhenDisabled={reason !== undefined}
						className="aria-disabled:cursor-not-allowed aria-disabled:opacity-50"
						data-agent-confirm={STARTS_REVIEW}
						onClick={onRequest}
					/>
				}
			>
				<RequestReviewIcon aria-hidden />
				{requesting ? REQUESTING : label}
			</TooltipTrigger>
			<TooltipContent>{reason}</TooltipContent>
		</Tooltip>
	);
}
