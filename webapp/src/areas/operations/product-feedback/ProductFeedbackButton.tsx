import { MessageSquarePlus } from "lucide-react";
import type { Ref } from "react";

import { Button } from "@/components/ui/button";
import { Tooltip, TooltipContent, TooltipShortcut, TooltipTrigger } from "@/components/ui/tooltip";
import { FEEDBACK_SHORTCUT } from "@/lib/keyboard-shortcuts";

export interface ProductFeedbackButtonProps {
	onSendFeedback: () => void;
	/** The person points at or focuses the button: a moment to load the composer before the press. */
	onPrepare?: () => void;
	ref?: Ref<HTMLButtonElement>;
}

/** The same action opens the composer at every viewport width. */
export function ProductFeedbackButton({
	onSendFeedback,
	onPrepare,
	ref,
}: ProductFeedbackButtonProps) {
	return (
		<Tooltip shortcut={FEEDBACK_SHORTCUT.keys[0]}>
			<TooltipTrigger
				render={
					<Button
						ref={ref}
						variant="action"
						className="w-9 @2xl/header:w-auto"
						aria-label="Send feedback about Hephaestus"
						onClick={onSendFeedback}
						onPointerEnter={onPrepare}
						onFocus={onPrepare}
					/>
				}
			>
				<MessageSquarePlus data-icon="inline-start" aria-hidden />
				<span className="hidden @2xl/header:inline">Send feedback</span>
			</TooltipTrigger>
			<TooltipContent>
				Send feedback about Hephaestus <TooltipShortcut />
			</TooltipContent>
		</Tooltip>
	);
}
