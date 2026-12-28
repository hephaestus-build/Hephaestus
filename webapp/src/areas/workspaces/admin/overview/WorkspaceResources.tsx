import type {
	PeriodUsage,
	MentoringActivity,
	WorkspaceRunDay,
	PeriodModelUsage,
} from "@/api/types.gen";
import type { ReviewTimingState } from "@/areas/reviews/admin/practice-reviews/ReviewTimeCard";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { Skeleton } from "@/components/ui/skeleton";
import { durationText } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import type { PanelState } from "@/lib/panel-state";
import { groupsOf } from "./resource-groups";

export type UsageState = PanelState<{ usage: PeriodUsage }>;

const groups = ["Review", "Mentoring", "Calibration", "Other"] as const;
function group(operation: string) {
	switch (operation) {
		case "REVIEW": {
			return "Review";
		}
		case "TURN":
		case "FEEDBACK":
		case "MENTORING": {
			return "Mentoring";
		}
		case "CALIBRATION": {
			return "Calibration";
		}
		default: {
			return "Other";
		}
	}
}
function sum<T>(rows: T[], read: (row: T) => number) {
	return rows.reduce((acc, row) => acc + read(row), 0);
}
function seconds(rows: WorkspaceRunDay[], key: "waiting" | "elapsed") {
	return rows.some((row) => row[key] !== undefined)
		? durationText(sum(rows, (row) => row[key] ?? 0))
		: "—";
}
function tokens(models: PeriodModelUsage[]) {
	return sum(models, (row) => row.inputTokens + row.outputTokens);
}
function cost(models: PeriodModelUsage[]) {
	const amount = sum(models, (row) => row.confirmedUsd);
	const unknown = sum(models, (row) => row.unmeasured);
	if (models.length === 0) {
		return "—";
	}
	if (!unknown) {
		return formatCostUsd(amount);
	}
	return amount === 0 ? "Unavailable" : `${formatCostUsd(amount)} + unpriced`;
}
function change(current: number, previous: number) {
	const diff = current - previous;
	return (diff > 0 ? "+" : "") + diff.toLocaleString();
}

interface ResourceProps {
	timing: ReviewTimingState;
	usage: UsageState;
	activity?: MentoringActivity;
	previousActivity?: MentoringActivity;
	previousUsage?: PeriodUsage;
	previousName?: string;
}

/** Runs start in the period. Token use and charges belong to the day of the call. */
export function WorkspaceResources({
	timing,
	usage,
	activity,
	previousActivity,
	previousUsage,
	previousName,
}: ResourceProps) {
	const days = activity?.days ?? [];
	const models = usage.status === "ready" ? usage.usage.models : [];
	const runs = sum(days, (row) => row.amount);
	const priorRuns = previousActivity ? sum(previousActivity.days, (row) => row.amount) : 0;
	const measured = timing.status === "ready" && !timing.stale ? timing.timing : undefined;
	const capacity = activity?.turnLimit;
	const inUse = activity?.active.filter(
		(row) => row.operation === "TURN" && row.state === "LEASED",
	).length;
	const compared =
		usage.status === "ready" &&
		!usage.usage.partialHistory &&
		previousUsage &&
		!previousUsage.partialHistory;
	return (
		<Card size="sm">
			<CardHeader>
				<CardTitle>Resources</CardTitle>
			</CardHeader>
			<CardContent className="@container space-y-3">
				{timing.status === "error" && (
					<QueryErrorAlert title="We could not load review time" {...timing} />
				)}
				{usage.status === "error" && <QueryErrorAlert title="We could not load usage" {...usage} />}
				{(timing.status === "loading" || usage.status === "loading") && (
					<Skeleton className="h-10 w-full" />
				)}
				<div className="flex flex-wrap items-baseline gap-x-6 gap-y-2 text-sm tabular-nums">
					{activity && (
						<span>
							<strong>{runs.toLocaleString()}</strong> {runs === 1 ? "run" : "runs"}
						</span>
					)}
					{measured && (
						<section aria-label="Review time" className="flex flex-wrap gap-x-6">
							<span>
								Median wait{" "}
								<strong>
									{measured.queue.medianSeconds === null
										? "—"
										: durationText(measured.queue.medianSeconds)}
								</strong>
							</span>
							<span>
								Median model run{" "}
								<strong>
									{measured.model.medianSeconds === null
										? "—"
										: durationText(measured.model.medianSeconds)}
								</strong>
							</span>
						</section>
					)}
					{usage.status === "ready" && (
						<section aria-label="AI spend">
							<span>AI spend</span> <strong>{cost(models)}</strong>
						</section>
					)}
				</div>
				{groups.map((name) => {
					const rows = days.filter((day) => group(day.operation) === name);
					const calls = models.filter((model) => group(model.operation) === name);
					if (rows.length === 0 && calls.length === 0) {
						return null;
					}
					const failed = rows.filter(
						(day) =>
							day.outcome !== undefined &&
							!["COMPLETED", "HANDED_OFF", "CANCELLED"].includes(day.outcome),
					);
					const byModel = groupsOf(calls, (row) => JSON.stringify([row.funding, row.model]));
					return (
						<div key={name} className="border-t pt-2">
							<Collapsible>
								<CollapsibleSummary className="w-full text-start">
									<div className="grid grow grid-cols-2 items-baseline gap-x-2 gap-y-1 tabular-nums @2xl:grid-cols-6">
										<span>{name === "Review" ? "Reviews" : name}</span>
										<span>
											{activity ? sum(rows, (row) => row.amount) : "—"}{" "}
											{sum(rows, (row) => row.amount) === 1 ? "run" : "runs"}
										</span>
										<span>{seconds(rows, "waiting")} wait</span>
										<span>{seconds(rows, "elapsed")} run</span>
										<span>{calls.length > 0 ? tokens(calls).toLocaleString() : "—"} tokens</span>
										<span>{cost(calls)}</span>
									</div>
								</CollapsibleSummary>
								<CollapsibleContent className="space-y-2 pb-2 text-sm">
									{activity && (
										<p>
											{sum(rows, (row) => row.retried)} retried · {sum(failed, (row) => row.amount)}{" "}
											failed
										</p>
									)}
									{Array.from(
										groupsOf(failed, (row) => row.outcome),
										([reason, items]) => (
											<p key={reason}>
												{sum(items, (row) => row.amount)} ·{" "}
												{reason?.replaceAll("_", " ").toLowerCase()}
											</p>
										),
									)}
									<ul className="divide-y">
										{Array.from(byModel, ([id, items]) => (
											<li
												key={id}
												className="flex flex-wrap items-baseline justify-between gap-2 py-2 tabular-nums"
											>
												<span className="wrap-anywhere">
													{items[0]?.model ?? "Unknown model"} ·{" "}
													{items[0]?.funding === "INSTANCE" ? "Shared" : "Workspace"}
												</span>
												<span>
													{sum(items, (row) => row.inputTokens).toLocaleString()} input ·{" "}
													{sum(items, (row) => row.outputTokens).toLocaleString()} output tokens
												</span>
												<span>{cost(items)}</span>
											</li>
										))}
									</ul>
								</CollapsibleContent>
							</Collapsible>
						</div>
					);
				})}
				{usage.status === "ready" && models.length === 0 && (
					<p className="text-sm text-muted-foreground">No usage recorded.</p>
				)}
				{usage.status === "ready" && usage.usage.partialHistory && (
					<p className="text-sm text-muted-foreground">Earlier usage may have expired.</p>
				)}
				{previousActivity && previousName !== undefined && activity && (
					<p className="text-sm text-muted-foreground tabular-nums">
						Compared with {previousName} · {change(runs, priorRuns)}{" "}
						{Math.abs(runs - priorRuns) === 1 ? "run" : "runs"}
						{compared === true && (
							<>
								{" "}
								· {change(tokens(models), tokens(previousUsage.models))} tokens ·{" "}
								{cost(previousUsage.models)} previous spend
							</>
						)}
					</p>
				)}
				{capacity !== undefined && (
					<p className="text-sm text-muted-foreground">
						This workspace uses {inUse} of {capacity} shared turn slots now.
					</p>
				)}
			</CardContent>
		</Card>
	);
}
