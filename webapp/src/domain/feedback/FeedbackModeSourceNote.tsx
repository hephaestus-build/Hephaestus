import { CornerDownRight, Pin } from "lucide-react";

import { cn } from "cn";
import {
	type FeedbackModeSource,
	feedbackModeSourceSentence,
} from "@/domain/learning/practice-feedback-mode";

export interface FeedbackModeSourceNoteProps {
	source: FeedbackModeSource;
	className?: string;
}

// Name both local and inherited feedback modes so silence cannot be mistaken for an unset value.
/**
 * One line on where the feedback mode of a practice comes from: set on the practice, or taken from the workspace.
 *
 * **Use it** beside each feedback mode that can be inherited.
 * **Not for** the mode itself: the control or `FeedbackSendingStatus` shows that.
 *
 * It names both cases, so that silence is never read as "not set". A pin marks a mode set here, and a
 * corner arrow marks an inherited one.
 */
export function FeedbackModeSourceNote({ source, className }: FeedbackModeSourceNoteProps) {
	const Icon = source.kind === "inherited" ? CornerDownRight : Pin;
	return (
		<span className={cn("inline-flex items-center gap-1.5", className)}>
			<Icon className="size-3.5 shrink-0 text-muted-foreground" aria-hidden />
			{feedbackModeSourceSentence(source)}
		</span>
	);
}
