import { Link } from "@tanstack/react-router";
import { useState } from "react";
import type { MentoringActivity, PeriodUsage, ReasonCount, ReviewFeedback } from "@/api/types.gen";
import type { PanelState } from "@/lib/panel-state";
import type { ProviderType } from "@/lib/provider/provider-terms";
import type { MentoringState } from "./WorkspaceNow";
import { WorkspaceResources, type UsageState } from "./WorkspaceResources";

import { Section } from "@/components/patterns/page/Section";
import { RangeControls } from "@/components/patterns/results/RangeControls";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { workspaceAdminEntries } from "@/lib/commands/admin-pages";

import type { OutcomeScope } from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import {
	REVIEW_RANGE_DEFS,
	REVIEW_RANGE_OPTIONS,
	type ReviewRange,
} from "@/areas/reviews/admin/practice-reviews/review-range";
import type {
	PreviousReviewPeriodState,
	ReviewOverviewState,
} from "@/areas/reviews/admin/practice-reviews/review-states";
import type { ReviewTimingState } from "@/areas/reviews/admin/practice-reviews/ReviewTimeCard";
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
	previousActivity?: MentoringActivity;
	previousUsage?: PeriodUsage;
	mentoring: MentoringState;
	bucket?: number;
	onSelect?: (date: number) => void;
	timing: ReviewTimingState;
	feedbackSupported?: boolean;
	locations?: PanelState<{ counts: ReasonCount[] }>;
	recent?: Pick<ReviewFeedback, "id" | "item" | "location" | "person" | "deliveredAt">[];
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
	previousActivity,
	previousUsage,
	mentoring,
	bucket: controlled,
	onSelect: change,
	timing,
	locations,
	recent,
	feedbackSupported = true,
}: WorkspaceReviewActivityProps) {
	const [local, setLocal] = useState<number>();
	const bucket = change ? controlled : local;
	const onSelect = change ?? setLocal;
	const rangeDef = REVIEW_RANGE_DEFS[range];
	const empty =
		overview.status === "ready" &&
		!overview.stale &&
		overview.overview.buckets.every(
			(day) => day.reviews === 0 && day.results === 0 && day.feedback === 0,
		) &&
		mentoring.status === "ready" &&
		mentoring.activity.days.length === 0 &&
		usage.status === "ready" &&
		usage.usage.models.length === 0 &&
		!usage.usage.partialHistory;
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
							Results by practice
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
			{empty ? (
				<Card size="sm">
					<CardContent>
						<p className="text-sm text-muted-foreground">No activity {rangeDef.during}.</p>
					</CardContent>
				</Card>
			) : (
				<>
					{overview.status === "error" ? (
						<QueryErrorAlert
							title="We could not load review activity"
							error={overview.error}
							pending={overview.pending}
							onRetry={overview.onRetry}
						/>
					) : (
						<WorkspaceReviewCalendar
							locations={locations}
							recent={recent}
							provider={provider}
							bucket={bucket}
							onSelect={onSelect}
							stages={
								feedbackSupported ? ["reviews", "results", "feedback"] : ["reviews", "results"]
							}
							activity={mentoring.status === "ready" ? mentoring.activity : undefined}
							previousActivity={previousActivity}
							state={overview}
							previous={previous}
							previousName={rangeDef.previous}
							scope={scope}
							workspaceSlug={workspaceSlug}
						/>
					)}

					{mentoring.status === "error" && (
						<QueryErrorAlert title="We could not load turns" {...mentoring} />
					)}
					{mentoring.status === "loading" && <p role="status">Loading turns…</p>}
					<WorkspaceResources
						timing={timing}
						usage={usage}
						activity={mentoring.status === "ready" ? mentoring.activity : undefined}
						previousActivity={previousActivity}
						previousUsage={previousUsage}
						previousName={rangeDef.previous}
					/>
				</>
			)}
		</Section>
	);
}
