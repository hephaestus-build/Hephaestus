import { ShareBar } from "@/components/patterns/metrics/ShareBar";
import { formatNumber } from "@/lib/numbers";

import type { OverviewLinks, OverviewReviewing as Reviewing } from "./work-overview";

export interface OverviewReviewingProps extends Pick<OverviewLinks, "listLink"> {
	reviewing: Reviewing;
}

/**
 * The code reviews of one type as a fact about the team: whether a person looked at each merged
 * request. It names nobody. Who reviewed what is on the request, as the tool shows it.
 */
export function OverviewReviewing({ reviewing, listLink }: OverviewReviewingProps) {
	const { noun, merged, reviewed } = reviewing;
	return (
		<div className="space-y-2">
			<p className="text-sm font-medium">
				Merged {merged.count === 1 ? noun.one : noun.many}
				<span className="ms-2 font-normal text-muted-foreground tabular-nums">
					{formatNumber(merged.count)}
				</span>
			</p>
			<ShareBar
				label={`Merged ${noun.many} by who reviewed them`}
				parts={[
					{
						key: "people",
						label: "Reviewed by a person",
						value: reviewed.count,
						fill: "bg-chart-3",
					},
					{
						key: "none",
						label: "No review by a person",
						// The two counts are two reads. A merge between them must not draw a negative part.
						value: Math.max(0, merged.count - reviewed.count),
						fill: "bg-muted-foreground",
					},
				]}
				partLink={(part) => (part.key === "people" ? listLink?.(reviewed.query) : undefined)}
			/>
		</div>
	);
}
