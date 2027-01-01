import { cn } from "cn";

import { formatNumber } from "@/lib/numbers";

import { type QuestionStatusCounts, questionStatusSegments } from "./question-status";

export interface QuestionStatusCountListProps {
	counts: QuestionStatusCounts;
	/** The name of the list: what the counts are of. */
	"aria-label": string;
	/** `sm` beside the small ring in a row of a list. */
	size?: "sm" | "md";
	className?: string;
}

/**
 * The counts beside a ring: one entry for each status that has a question, in the order of the ring.
 * Without a question there is no list, because an empty one would claim a count of nothing.
 */
export function QuestionStatusCountList({
	counts,
	size = "md",
	className,
	...props
}: QuestionStatusCountListProps) {
	const segments = questionStatusSegments(counts);
	if (segments.length === 0) {
		return null;
	}
	return (
		<ul
			className={cn(
				"flex flex-row flex-wrap gap-x-4 gap-y-1 text-muted-foreground",
				size === "sm" ? "text-xs" : "text-sm",
				className,
			)}
			{...props}
		>
			{segments.map(({ status, count, colorClass, label, icon: Icon }) => (
				<li key={status} className="inline-flex items-center gap-1.5 whitespace-nowrap">
					<Icon
						aria-hidden
						className={cn("shrink-0", size === "sm" ? "size-3.5" : "size-4", colorClass)}
					/>
					<span className="font-semibold text-foreground tabular-nums">{formatNumber(count)}</span>
					{label}
				</li>
			))}
		</ul>
	);
}
