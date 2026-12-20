import { MessageSquarePlus } from "lucide-react";
import type { Ref } from "react";

import { Button } from "@/components/ui/button";
import { Kbd } from "@/components/ui/kbd";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { FEEDBACK_SHORTCUT, shortcutAria, shortcutLabel } from "@/lib/keyboard-shortcuts";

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
		<Tooltip>
			<TooltipTrigger
				render={
					<Button
						ref={ref}
						variant="ghost"
						className="w-8 @2xl/header:w-auto"
						aria-label="Send feedback about Hephaestus"
						aria-keyshortcuts={shortcutAria(FEEDBACK_SHORTCUT)}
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
				<span className="flex items-center gap-2">
					Send feedback about Hephaestus <Kbd>{shortcutLabel(FEEDBACK_SHORTCUT)}</Kbd>
				</span>
			</TooltipContent>
		</Tooltip>
	);
}
