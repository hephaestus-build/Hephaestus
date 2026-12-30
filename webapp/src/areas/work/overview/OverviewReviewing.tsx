import { ShareBar, type SharePart } from "@/components/patterns/metrics/ShareBar";
import { InlineLink } from "@/components/ui/inline-link";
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
 * Reviewing as a load the team shares: whether a person looked at each merged change, how few
 * people gave half of the reviews, and what the reviews said. It names nobody. Who reviewed what
 * is on the item, as the tool shows it.
 */
export function OverviewReviewing({ reviewing, listLink }: OverviewReviewingProps) {
	const { merged, verdicts } = reviewing;
	const coverage: SharePart[] = [
		{ key: "people", label: "reviewed by a person", value: merged.byPeople, fill: "bg-chart-3" },
		{
			key: "automation",
			label: "by automation only",
			value: merged.byAutomationOnly,
			fill: "bg-chart-4",
		},
		{
			key: "none",
			label: "without a review",
			value: merged.unreviewed,
			fill: "bg-muted-foreground",
		},
	];
	const said: SharePart[] = [
		{ key: "approved", label: "approved", value: verdicts.approved, fill: "bg-chart-2" },
		{
			key: "changes",
			label: "requested changes",
			value: verdicts.changesRequested,
			fill: "bg-chart-1",
		},
		{ key: "commented", label: "commented", value: verdicts.commented, fill: "bg-chart-5" },
	];
	const dots = Math.min(reviewing.reviewers, MAX_DOTS);
	const filled = Math.max(1, Math.round((reviewing.halfBy / reviewing.reviewers) * dots));
	return (
		<div className="space-y-5">
			<div className="space-y-2">
				<p className="text-sm text-muted-foreground">Merged {reviewing.noun.many}</p>
				<ShareBar
					label={`Merged ${reviewing.noun.many} by who reviewed them`}
					parts={coverage}
					partLink={(part) => listLink?.(`merged&review=${part.key}`)}
				/>
			</div>
			{reviewing.reviewers > 0 && (
				<div className="space-y-2">
					<p className="text-sm">
						<span className="text-muted-foreground">Half of the </span>
						<InlineLink tone="count" render={listLink?.("reviews")}>
							{formatNumber(reviewing.reviews)} reviews
						</InlineLink>
						<span className="text-muted-foreground"> came from </span>
						<span className="font-semibold">
							{formatNumber(reviewing.halfBy)} of {formatNumber(reviewing.reviewers)} people
						</span>
					</p>
					{reviewing.reviewers >= MIN_FOR_DOTS && (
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
					)}
				</div>
			)}
			<div className="space-y-2">
				<p className="text-sm text-muted-foreground">What the reviews said</p>
				<ShareBar
					label="Reviews by what they said"
					parts={said}
					partLink={(part) => listLink?.(`reviews&verdict=${part.key}`)}
				/>
			</div>
		</div>
	);
}
