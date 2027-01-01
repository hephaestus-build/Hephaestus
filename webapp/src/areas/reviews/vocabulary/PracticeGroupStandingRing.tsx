import { ShareRing } from "@/components/patterns/metrics/ShareRing";

import { type StandingCounts, summarizeStandingCounts } from "./standing-counts";

export interface PracticeGroupStandingRingProps {
	/**
	 * How many practices sit at each standing, `countPracticeStandings`; the legend beside it
	 * reads the same counts.
	 */
	counts: StandingCounts;
	/** `lg` beside a summary box, `sm` in a table cell. */
	size?: "lg" | "sm";
	className?: string;
}

/**
 * One arc per standing present, in registry order — what needs attention first. Decorative: the
 * same counts stand beside it as text.
 */
export function PracticeGroupStandingRing({
	counts,
	size = "lg",
	className,
}: PracticeGroupStandingRingProps) {
	return (
		<ShareRing
			parts={summarizeStandingCounts(counts).map(({ standing, count, colorClass }) => ({
				key: standing,
				value: count,
				colorClass,
			}))}
			size={size === "sm" ? "md" : "lg"}
			className={className}
		/>
	);
}
