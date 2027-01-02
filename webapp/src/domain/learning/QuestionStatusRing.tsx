import { ShareRing } from "@/components/patterns/metrics/ShareRing";

import { type QuestionStatusCounts, questionStatusSegments } from "./question-status";

export interface QuestionStatusRingProps {
	/** How many questions have each status (`countQuestionStatuses`). */
	counts: QuestionStatusCounts;
	/** `lg` in a summary, `sm` in a row of a list. */
	size?: "lg" | "sm";
	className?: string;
}

/**
 * One arc for each status that has a question, what needs attention first. It shows how many
 * questions have a status, and it is never one figure for a person. The counts stand beside it as
 * text.
 */
export function QuestionStatusRing({ counts, size, className }: QuestionStatusRingProps) {
	return (
		<ShareRing
			parts={questionStatusSegments(counts).map(({ status, count, colorClass }) => ({
				key: status,
				value: count,
				colorClass,
			}))}
			size={size}
			className={className}
		/>
	);
}
