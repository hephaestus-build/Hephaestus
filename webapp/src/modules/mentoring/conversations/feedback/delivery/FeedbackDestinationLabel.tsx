import { cn } from "cn";
import type { ReviewFeedback } from "@/api/types.gen";
import { statusToneClass } from "@/components/patterns/status/status-def";
import { Sentence } from "@/domain/items/sentence";
import {
	destinationSentence,
	feedbackDestinationDef,
} from "@/modules/mentoring/conversations/feedback-destination";

export interface FeedbackDestinationLabelProps {
	feedback: Pick<ReviewFeedback, "destination" | "item">;
	className?: string;
}

/** The receipt and the referenced work describe separate destinations. */
export function FeedbackDestinationLabel({ feedback, className }: FeedbackDestinationLabelProps) {
	const def = feedbackDestinationDef(feedback);
	const Icon = def.icon;
	return (
		<span className={cn("inline-flex max-w-full min-w-0 items-center gap-1.5", className)}>
			<Icon aria-hidden className={cn("size-3.5 shrink-0", statusToneClass(def.badgeVariant))} />
			<span className="min-w-0 break-words">
				<Sentence parts={destinationSentence(feedback.destination, feedback.item)} />
			</span>
		</span>
	);
}
