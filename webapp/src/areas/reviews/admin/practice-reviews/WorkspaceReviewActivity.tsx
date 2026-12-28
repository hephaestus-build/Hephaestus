import { Link } from "@tanstack/react-router";
import { useState } from "react";
import type { ProviderType } from "@/lib/provider/provider-terms";
import type { MentoringState } from "./WorkspaceNow";
import { WorkspaceResources, type UsageState } from "./WorkspaceResources";

import { Section } from "@/components/patterns/page/Section";
import { RangeControls } from "@/components/patterns/results/RangeControls";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { workspaceAdminEntries } from "@/lib/commands/admin-pages";

import type { OutcomeScope } from "./review-outcomes";
import { REVIEW_RANGE_DEFS, REVIEW_RANGE_OPTIONS, type ReviewRange } from "./review-range";
import type { PreviousReviewPeriodState, ReviewOverviewState } from "./review-states";
import type { ReviewTimingState } from "./ReviewTimeCard";
import { WorkspaceReviewCalendar } from "./WorkspaceReviewCalendar";

export interface WorkspaceReviewActivityProps {
	workspaceSlug: string;
	provider?: ProviderType;
	range: ReviewRange;
	onRangeChange: (range: ReviewRange) => void;
	scope: OutcomeScope;
	overview: ReviewOverviewState;
	previous: PreviousReviewPeriodState;
	usage: UsageState;
	mentoring: MentoringState;
	bucket?: number;
	onSelect?: (date: number) => void;
	timing: ReviewTimingState;
	feedbackSupported?: boolean;
}

export function WorkspaceReviewActivity({
	provider,
	workspaceSlug,
	range,
	onRangeChange,
	scope,
	overview,
	previous,
	usage,
	mentoring,
	bucket: controlled,
	onSelect: change,
	timing,
	feedbackSupported = true,
}: WorkspaceReviewActivityProps) {
	const [local, setLocal] = useState<number>();
	const bucket = change ? controlled : local;
	const onSelect = change ?? setLocal;
	const rangeDef = REVIEW_RANGE_DEFS[range];
	const report = workspaceAdminEntries({ workspaceSlug, isOwner: false })
		.flatMap(({ pages }) => pages)
		.find(({ id }) => id === "practice-reviews")?.link;
	return (
		<Section
			title="Activity"
			actions={
				<div className="flex flex-wrap items-center gap-2">
					<div>
						<Button
							variant="outline"
							size="sm"
							render={<Link {...report} search={{ range }} hash="practice-review-counts" />}
						>
							Practice report
						</Button>
					</div>
					<RangeControls
						options={REVIEW_RANGE_OPTIONS}
						range={range}
						onRangeChange={onRangeChange}
						updating={overview.status === "ready" && overview.stale}
					/>{" "}
				</div>
			}
		>
			<WorkspaceResources timing={timing} usage={usage} />
			{overview.status === "error" ? (
				<QueryErrorAlert
					title="We could not load review activity"
					error={overview.error}
					pending={overview.pending}
					onRetry={overview.onRetry}
				/>
			) : (
				<WorkspaceReviewCalendar
					provider={provider}
					bucket={bucket}
					onSelect={onSelect}
					stages={["reviews", "results"]}
					state={overview}
					previous={previous}
					previousName={rangeDef.previous}
					scope={scope}
					workspaceSlug={workspaceSlug}
				/>
			)}
			<div className="space-y-3">
				<h3 className="text-base font-semibold">Mentoring</h3>
				{mentoring.status === "ready" && (
					<p className="text-sm">
						<strong className="text-lg font-medium tabular-nums">{mentoring.activity.turns}</strong>{" "}
						{mentoring.activity.turns === 1 ? "turn" : "turns"} {rangeDef.during}
					</p>
				)}
				{mentoring.status === "error" && (
					<QueryErrorAlert title="We could not load turns" {...mentoring} />
				)}
				{mentoring.status === "loading" && <p role="status">Loading turns…</p>}
				{feedbackSupported && overview.status !== "error" && (
					<WorkspaceReviewCalendar
						bucket={bucket}
						onSelect={onSelect}
						stages={["feedback"]}
						state={overview}
						previous={previous}
						previousName={rangeDef.previous}
						scope={scope}
						workspaceSlug={workspaceSlug}
					/>
				)}
			</div>
		</Section>
	);
}
