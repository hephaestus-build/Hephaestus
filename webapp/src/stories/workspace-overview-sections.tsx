import { WorkspaceBudgetSnapshot } from "@/areas/ai-models/admin/usage/WorkspaceBudgetSnapshot";
import { loads } from "@/areas/reviews/admin/overview/review-flow-fixtures";
import { WorkspaceNow } from "@/areas/reviews/admin/overview/WorkspaceNow";
import {
	InProgress,
	Idle,
	Held,
	Delayed,
} from "@/areas/reviews/admin/overview/WorkspaceNow.stories";
import { WorkspaceReviewActivity } from "@/areas/reviews/admin/overview/WorkspaceReviewActivity";
import type { ReviewRange } from "@/areas/reviews/admin/practice-reviews/review-range";
import { Stateful } from "@/stories/stateful";
import { activityPeriod, monthlyBudget, type Phase } from "./overview-activity-fixtures";

export function reviewSections(phase: Phase) {
	const now = {
		busy: InProgress,
		held: Held,
		new: Idle,
		first: Idle,
		quiet: Idle,
		recovered: Idle,
		fault: Delayed,
	};
	const current = now[phase].composed.args;
	const first = phase === "first";
	const queue = first ? { status: "ready" as const, queue: loads.first } : current.queue;
	const budget = monthlyBudget(phase);
	const active = current.mentoring.status === "ready" ? current.mentoring.activity.active : [];

	return {
		now: <WorkspaceNow {...current} queue={queue} workspaceSlug="orbit" />,
		reviewActivity: (
			<Stateful<ReviewRange> initial={phase === "recovered" ? "7d" : "30d"}>
				{(range, setRange) => {
					const { overview, activity, timing, usage, scope, locations, withheldLocations } =
						activityPeriod(phase, range);
					const before = range === "all" ? undefined : activityPeriod(phase, range, true);
					return (
						<WorkspaceReviewActivity
							workspaceSlug="orbit"
							range={range}
							onRangeChange={setRange}
							locations={locations}
							withheldLocations={withheldLocations}
							scope={range === "all" ? { liveOnly: true } : scope}
							previous={
								before
									? { status: "ready", period: { overview: before.overview } }
									: { status: "none" }
							}
							previousActivity={before?.activity}
							previousUsage={before?.usage}
							overview={{ status: "ready", overview, stale: false }}
							mentoring={{ status: "ready", activity: { ...activity, active } }}
							usage={{ status: "ready", usage }}
							budget={<WorkspaceBudgetSnapshot workspaceSlug="orbit" view={budget} />}
							timing={{ status: "ready", timing, stale: false }}
						/>
					);
				}}
			</Stateful>
		),
	};
}
