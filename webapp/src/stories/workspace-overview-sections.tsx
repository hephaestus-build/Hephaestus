import { WorkspaceBudgetLines } from "@/areas/ai-models/admin/usage/WorkspaceBudgetLines";
import { loads } from "@/areas/reviews/admin/overview/review-flow-fixtures";
import { WorkspaceActivitySummary } from "@/areas/reviews/admin/overview/WorkspaceActivitySummary";
import {
	InProgress,
	Idle,
	Held,
	Delayed,
} from "@/areas/reviews/admin/overview/WorkspaceNow.stories";
import { WorkspaceNowLine } from "@/areas/reviews/admin/overview/WorkspaceNowLine";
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
		now: <WorkspaceNowLine {...current} queue={queue} workspaceSlug="orbit" />,
		reviewActivity: (
			<Stateful<ReviewRange> initial={phase === "recovered" ? "7d" : "30d"}>
				{(range, setRange) => {
					const { overview, activity, usage, scope } = activityPeriod(phase, range);
					return (
						<WorkspaceActivitySummary
							workspaceSlug="orbit"
							state={{
								status: "ready",
								period: { overview, activity: { ...activity, active }, usage },
								previous: range === "all" ? undefined : activityPeriod(phase, range, true),
								range,
								scope: range === "all" ? { liveOnly: true } : scope,
							}}
							range={range}
							onRangeChange={setRange}
							practices={overview.practices.map(({ practiceSlug, practiceName }) => ({
								slug: practiceSlug,
								name: practiceName,
							}))}
							activityLink={(part) => <a href={`#${part}`} />}
							budget={<WorkspaceBudgetLines workspaceSlug="orbit" view={budget} />}
						/>
					);
				}}
			</Stateful>
		),
	};
}
