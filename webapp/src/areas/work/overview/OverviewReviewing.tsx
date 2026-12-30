import { ShareBar, type SharePart } from "@/components/patterns/metrics/ShareBar";
import { formatNumber } from "@/lib/numbers";

import { cn } from "cn";

import type { OverviewLinks, OverviewReviewing as Reviewing } from "./work-overview";

export interface OverviewReviewingProps extends Pick<OverviewLinks, "listLink"> {
	reviewing: Reviewing;
}

/** Below this many reviewers a row of dots would point at people. */
const MIN_FOR_DOTS = 5;
const MAX_DOTS = 40;

/**
 * Code reviews as a fact about the team: what the reviews said, how few people gave half of
 * them, and whether a person looked at each merged request. It names nobody. Who reviewed what
 * is on the request, as the tool shows it.
 */
export function OverviewReviewing({ reviewing, listLink }: OverviewReviewingProps) {
	const { merged, verdicts } = reviewing;
	const coverage: SharePart[] = [
		{ key: "people", label: "Reviewed by a person", value: merged.byPeople, fill: "bg-chart-3" },
		{
			key: "automation",
			label: "Automation only",
			value: merged.byAutomationOnly,
			fill: "bg-chart-4",
		},
		{
			key: "none",
			label: "No reviews",
			value: merged.unreviewed,
			fill: "bg-muted-foreground",
		},
	];
	const said: SharePart[] = [
		{ key: "approved", label: "Approved", value: verdicts.approved, fill: "bg-chart-2" },
		{
			key: "changes_requested",
			label: "Changes requested",
			value: verdicts.changesRequested,
			fill: "bg-chart-1",
		},
		{ key: "commented", label: "Commented", value: verdicts.commented, fill: "bg-chart-5" },
	];
	const { distribution } = reviewing;
	const dots = Math.min(distribution?.reviewers ?? 0, MAX_DOTS);
	const filled =
		distribution === undefined
			? 0
			: Math.max(1, Math.round((distribution.halfBy / distribution.reviewers) * dots));
	return (
		<div className="space-y-5">
			<ShareBar
				label="Code reviews by what they said"
				parts={said}
				partLink={(part) => listLink?.(`${reviewing.query}&verdict=${part.key}`)}
			/>
			{distribution !== undefined && distribution.reviewers >= MIN_FOR_DOTS && (
				<div className="space-y-2">
					<p className="text-sm text-muted-foreground">
						<span className="font-semibold text-foreground tabular-nums">
							{formatNumber(distribution.halfBy)} of {formatNumber(distribution.reviewers)}
						</span>{" "}
						reviewers submitted at least half the reviews
					</p>
					<div aria-hidden className="flex flex-wrap gap-1">
						{Array.from({ length: dots }, (_, index) => (
							<span
								key={index}
								className={cn(
									"size-2.5 rounded-full",
									index < filled ? "bg-chart-3" : "border border-control-edge",
								)}
							/>
						))}
					</div>
				</div>
			)}
			<div className="space-y-2">
				<p className="text-sm font-medium">
					Merged {reviewing.noun.many}
					<span className="ms-2 font-normal text-muted-foreground tabular-nums">
						{formatNumber(merged.byPeople + merged.byAutomationOnly + merged.unreviewed)}
					</span>
				</p>
				<ShareBar
					label={`Merged ${reviewing.noun.many} by who reviewed them`}
					parts={coverage}
					partLink={(part) => listLink?.(`${merged.query}&codeReview=${part.key}`)}
				/>
			</div>
		</div>
	);
}
