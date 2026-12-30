import { ArrowDownRightIcon, ArrowRightIcon, ArrowUpRightIcon } from "lucide-react";

import { cn } from "cn";
import { formatNumber } from "@/lib/numbers";

export interface DeltaProps {
	current: number;
	/** The same count in the period before. Undefined when there is none to compare with. */
	previous: number | undefined;
	/** The period before, as the line ends: "the 30 days before". */
	period: string;
	className?: string;
}

/**
 * A count against the same count in the period before: an arrow and the earlier count itself, so
 * the reader sees both values and nothing is left to subtract.
 * It takes no colour of a verdict. More activity is not better and less is not worse; the reader
 * who knows the team decides what a change means.
 */
export function Delta({ current, previous, period, className }: DeltaProps) {
	if (previous === undefined) {
		return null;
	}
	const difference = current - previous;
	let Icon = ArrowRightIcon;
	let direction = "the same as";
	if (difference > 0) {
		Icon = ArrowUpRightIcon;
		direction = "up from";
	} else if (difference < 0) {
		Icon = ArrowDownRightIcon;
		direction = "down from";
	}
	return (
		<p className={cn("flex items-center gap-1 text-xs text-muted-foreground", className)}>
			<Icon aria-hidden className="size-3.5 shrink-0" />
			<span>
				<span className="sr-only">{direction} </span>
				<span className="font-medium text-foreground tabular-nums">
					{formatNumber(previous)}
				</span>{" "}
				in {period}
			</span>
		</p>
	);
}
