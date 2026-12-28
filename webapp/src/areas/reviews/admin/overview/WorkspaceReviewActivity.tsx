import type { ReactNode } from "react";
import type { MentoringActivity, PeriodUsage, ReasonCount } from "@/api/types.gen";
import type { PanelState } from "@/lib/panel-state";
import type { ProviderType } from "@/lib/provider/provider-terms";
import type { MentoringState } from "./WorkspaceNow";
import { WorkspaceResources, type UsageState } from "./WorkspaceResources";

import { Section } from "@/components/patterns/page/Section";
import { RangeControls } from "@/components/patterns/results/RangeControls";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Card, CardHeader, CardTitle, CardContent } from "@/components/ui/card";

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
import { utcDayWindow } from "@/lib/date-range-search";
import { runTimeline } from "./review-timeline";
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
	budget?: ReactNode;
	previousActivity?: MentoringActivity;
	previousUsage?: PeriodUsage;
	mentoring: MentoringState;
	timing: ReviewTimingState;
	feedbackSupported?: boolean;
	locations?: PanelState<{ counts: ReasonCount[] }>;
	withheldLocations?: PanelState<{ counts: ReasonCount[] }>;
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
	budget,
	previousActivity,
	previousUsage,
	mentoring,
	timing,
	locations,
	withheldLocations,
	feedbackSupported = true,
}: WorkspaceReviewActivityProps) {
	const rangeDef = REVIEW_RANGE_DEFS[range];
	const compare = range !== "today" && range !== "all";
	const activity = mentoring.status === "ready" ? mentoring.activity : undefined;
	const timeline = runTimeline(
		overview.status === "ready" && !overview.stale ? overview.overview : undefined,
		activity,
		usage.status === "ready" ? usage.usage : undefined,
		utcDayWindow(scope),
	);
	const empty =
		overview.status === "ready" &&
		!overview.stale &&
		overview.overview.buckets.every(
			(day) => day.reviews === 0 && day.results === 0 && day.feedback === 0,
		) &&
		mentoring.status === "ready" &&
		mentoring.activity.days.length === 0 &&
		mentoring.activity.testDays.length === 0 &&
		usage.status === "ready" &&
		usage.usage.models.length === 0 &&
		!usage.usage.partialHistory;
	return (
		<Section
			title="Activity"
			actions={
				<RangeControls
					options={REVIEW_RANGE_OPTIONS}
					range={range}
					onRangeChange={onRangeChange}
					updating={overview.status === "ready" && overview.stale}
				/>
			}
		>
			{empty ? (
				<p className="text-sm text-muted-foreground">No activity {rangeDef.during}.</p>
			) : (
				<div className="grid gap-4">
					<Card size="sm">
						<CardHeader>
							<CardTitle render={<h3>Work and feedback</h3>} />
						</CardHeader>
						<CardContent>
							{overview.status === "error" && (
								<QueryErrorAlert
									title="We could not load review activity"
									error={overview.error}
									pending={overview.pending}
									onRetry={overview.onRetry}
								/>
							)}
							<WorkspaceReviewCalendar
								timeline={timeline}
								locations={locations}
								withheldLocations={withheldLocations}
								provider={provider}
								stages={
									feedbackSupported ? ["reviews", "results", "feedback"] : ["reviews", "results"]
								}
								activity={activity}
								previousActivity={compare ? previousActivity : undefined}
								state={overview}
								previous={compare ? previous : { status: "none" }}
								previousName={rangeDef.previous}
								scope={scope}
								workspaceSlug={workspaceSlug}
							/>

							{mentoring.status === "error" && (
								<QueryErrorAlert title="We could not load run activity" {...mentoring} />
							)}
							{mentoring.status === "loading" && <p role="status">Loading run activity…</p>}
						</CardContent>
					</Card>
					<WorkspaceResources
						timeline={timeline}
						timing={timing}
						usage={usage}
						budget={budget}
						activity={activity}
						previousActivity={compare ? previousActivity : undefined}
						previousUsage={compare ? previousUsage : undefined}
						previousName={rangeDef.previous}
					/>
				</div>
			)}
		</Section>
	);
}
