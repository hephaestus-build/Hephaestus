import { Link } from "@tanstack/react-router";
import { ClockIcon, CoinsIcon } from "lucide-react";
import type {
	PeriodUsage,
	MentoringActivity,
	WorkspaceRunDay,
	PeriodModelUsage,
} from "@/api/types.gen";
import type { ReviewTimingState } from "@/areas/reviews/admin/practice-reviews/ReviewTimeCard";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Collapsible, CollapsibleSummary, CollapsibleContent } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { Meter } from "@/components/ui/meter";
import { Skeleton } from "@/components/ui/skeleton";
import { durationText } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import type { PanelState } from "@/lib/panel-state";
import { ActivityRow } from "./ActivityRow";
import { groupsOf } from "./resource-groups";
import { byDate, type Timeline } from "./review-timeline";
import { runStopLabel } from "./run-outcomes";

export type UsageState = PanelState<{ usage: PeriodUsage }>;

const groups = ["Reviews", "Mentoring", "Calibration", "Other"] as const;
function group(operation: string) {
	switch (operation) {
		case "REVIEW": {
			return "Reviews";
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
function cost(models: Pick<PeriodModelUsage, "confirmedUsd" | "unmeasured">[]) {
	const amount = sum(models, (row) => row.confirmedUsd);
	const unknown = sum(models, (row) => row.unmeasured);
	if (models.length === 0) {
		return "—";
	}
	if (!unknown) {
		return formatCostUsd(amount);
	}
	return amount === 0 ? "Unavailable" : `${formatCostUsd(amount)} measured`;
}
interface ResourceProps {
	timeline?: Timeline;
	workspaceSlug?: string;
	timing: ReviewTimingState;
	usage: UsageState;
	activity?: MentoringActivity;
	previousActivity?: MentoringActivity;
	previousUsage?: PeriodUsage;
	previousName?: string;
}

type Operation = (typeof groups)[number];

function Shares({
	label,
	rows,
}: {
	label: string;
	rows: { name: Operation; amount: number | undefined; value: string }[];
}) {
	const total = sum(rows, (r) => r.amount ?? 0);
	return (
		<ul
			aria-label={label}
			className="grid grid-cols-[auto_minmax(2rem,1fr)_minmax(4.5rem,auto)] items-center gap-x-3 gap-y-1.5"
		>
			{rows.map(({ name, amount, value }) => (
				<li key={name} className="col-span-full grid grid-cols-subgrid items-center">
					<span>{name}</span>
					{total > 0 && amount !== undefined ? (
						<Meter aria-label={`${name} share of ${label}`} value={amount} max={total} />
					) : (
						<span />
					)}
					<span className="text-right font-medium wrap-anywhere">{value}</span>
				</li>
			))}
		</ul>
	);
}

const elapsed = (rows: WorkspaceRunDay[]) => sum(rows, (r) => r.elapsed ?? 0);
const amount = (rows: WorkspaceRunDay[]) => sum(rows, (r) => r.amount);
const charges = (rows: PeriodModelUsage[]) => sum(rows, (r) => r.confirmedUsd);

function operationOrder(a: { operation: string }, b: { operation: string }) {
	return (
		groups.indexOf(group(a.operation)) - groups.indexOf(group(b.operation)) ||
		a.operation.localeCompare(b.operation)
	);
}

function ModelDetails({ models }: { models: PeriodModelUsage[] }) {
	return (
		<CollapsibleContent>
			<ul className="grid gap-x-8 gap-y-2 pb-5 text-sm @3xl:grid-cols-2">
				{Array.from(
					groupsOf([...models].sort(operationOrder), (row) =>
						JSON.stringify([row.operation, row.funding, row.model]),
					),
					([id, rows]) => {
						const model = rows[0];
						if (!model) {
							return null;
						}
						return (
							<li key={id} className="grid content-start gap-1 border-t py-2">
								<div className="flex items-start justify-between gap-3">
									<span className="font-medium wrap-anywhere">
										{model.model ?? "Unknown model"} · {group(model.operation)}
									</span>
									<span className="shrink-0">{cost(rows)}</span>
								</div>
								<span className="text-xs text-muted-foreground">
									{model.funding === "INSTANCE" ? "Shared" : "Workspace"} ·{" "}
									{sum(rows, (r) => r.inputTokens).toLocaleString()} input ·{" "}
									{sum(rows, (r) => r.outputTokens).toLocaleString()} output tokens
								</span>
							</li>
						);
					},
				)}
			</ul>
		</CollapsibleContent>
	);
}

function operationLabel(operation: string) {
	if (operation === "TURN") {
		return "Mentoring from messages";
	}
	if (operation === "FEEDBACK") {
		return "Mentoring after reviews";
	}
	return group(operation);
}

function RunDetails({ days }: { days: WorkspaceRunDay[] }) {
	return (
		<CollapsibleContent>
			<ul className="grid gap-x-8 gap-y-2 pb-5 text-sm @3xl:grid-cols-2">
				{Array.from(
					groupsOf([...days].sort(operationOrder), (row) => row.operation),
					([operation, rows]) => {
						const completed = rows.filter(
							(r) => r.outcome === "COMPLETED" && r.completionSeconds !== undefined,
						);
						const count = amount(rows);
						const retried = sum(rows, (r) => r.retried);
						const failed = rows.filter(
							(r) =>
								r.outcome !== undefined &&
								!["COMPLETED", "HANDED_OFF", "CANCELLED"].includes(r.outcome),
						);
						const title = operationLabel(operation);
						return (
							<li key={operation} className="grid content-start gap-1 border-t py-2">
								<div className="flex items-start justify-between gap-3">
									<span className="font-medium">{title}</span>
									<span>
										{count} {count === 1 ? "run" : "runs"}
									</span>
								</div>
								<div className="flex flex-wrap gap-x-3 gap-y-1 text-xs text-muted-foreground">
									<span>Total wait {seconds(rows, "waiting")}</span>
									<span>Run time {seconds(rows, "elapsed")}</span>
									{completed.length > 0 && (
										<span>
											Average time to finish, including wait{" "}
											{durationText(
												sum(completed, (r) => r.completionSeconds ?? 0) / amount(completed),
											)}
										</span>
									)}
									{retried > 0 && <span>{retried} retried</span>}
									{Array.from(
										groupsOf(failed, (r) => r.outcome),
										([reason, items]) => (
											<span key={reason}>
												{amount(items)} {runStopLabel(reason)}
											</span>
										),
									)}
								</div>
							</li>
						);
					},
				)}
			</ul>
		</CollapsibleContent>
	);
}

/** Runs count on their creation date. Token use and charges belong to the day of the call. */
export function WorkspaceResources({
	timeline,
	workspaceSlug,
	timing,
	usage,
	activity,
	previousActivity,
	previousUsage,
	previousName,
}: ResourceProps) {
	const days = activity?.days ?? [];
	const models = usage.status === "ready" ? usage.usage.models : [];
	const spendShares = groups.flatMap((name) => {
		const calls = models.filter((r) => group(r.operation) === name);
		if (calls.length === 0) {
			return [];
		}
		const measuredCharge = calls.some((r) => r.unmeasured === 0 || r.confirmedUsd > 0);
		return [{ name, amount: measuredCharge ? charges(calls) : undefined, value: cost(calls) }];
	});
	const timeShares = groups.flatMap((name) => {
		const rows = days.filter((r) => group(r.operation) === name);
		if (rows.length === 0) {
			return [];
		}
		return [
			{
				name,
				amount: rows.some((r) => r.elapsed !== undefined) ? elapsed(rows) : undefined,
				value: seconds(rows, "elapsed"),
			},
		];
	});
	const priorTime = previousActivity && elapsed(previousActivity.days);
	const hasRunTime = days.some((row) => row.elapsed !== undefined);
	const period = usage.status === "ready" ? usage.usage : undefined;
	const measured = timing.status === "ready" && !timing.stale ? timing.timing : undefined;
	return (
		<section aria-label="Resources" className="@container">
			<div className="flex items-center justify-between">
				<h3 className="font-semibold">Resources</h3>
				{workspaceSlug !== undefined && (
					<InlineLink
						size="sm"
						render={<Link params={{ workspaceSlug }} to="/w/$workspaceSlug/admin/usage" />}
					>
						Usage and budget
					</InlineLink>
				)}
			</div>
			<div className="divide-y">
				{timing.status === "error" && (
					<QueryErrorAlert title="We could not load review time" {...timing} />
				)}
				{usage.status === "error" && <QueryErrorAlert title="We could not load usage" {...usage} />}
				{(timing.status === "loading" || usage.status === "loading") && (
					<Skeleton className="h-10 w-full" />
				)}

				{period && models.length > 0 && (
					<Collapsible>
						<ActivityRow
							accessory={`${tokens(models).toLocaleString()} tokens`}
							label="AI spend"
							icon={CoinsIcon}
							value={cost(period.totals)}
							comparison={spendChange(period, previousUsage, previousName)}
							timeline={timeline}
							rows={
								timeline &&
								byDate(timeline, models, (rows) =>
									rows.some((row) => row.unmeasured > 0) ||
									(rows.length === 0 && period.partialHistory)
										? null
										: sum(rows, (r) => r.confirmedUsd),
								)
							}
							formatValue={formatCostUsd}
						>
							<section aria-label="AI spend" className="space-y-2">
								<Shares label="measured spend" rows={spendShares} />
								<div className="flex flex-wrap items-center justify-between gap-x-3">
									<div className="flex flex-wrap gap-x-3 text-xs text-muted-foreground">
										{period.totals.map((row) => (
											<span key={row.funding}>
												{row.funding === "INSTANCE" ? "Shared" : "Workspace"} {cost([row])}
											</span>
										))}
									</div>
									<CollapsibleSummary>Models and tokens</CollapsibleSummary>
								</div>
							</section>
						</ActivityRow>
						<ModelDetails models={models} />
					</Collapsible>
				)}
				{(days.length > 0 ||
					measured?.queue.medianSeconds != null ||
					measured?.model.medianSeconds != null) && (
					<Collapsible>
						<ActivityRow
							accessory={
								days.some((row) => row.waiting !== undefined)
									? `Total wait ${seconds(days, "waiting")}`
									: undefined
							}
							label="Run time"
							icon={ClockIcon}
							value={seconds(days, "elapsed")}
							comparison={
								previousName !== undefined && priorTime !== undefined && priorTime > 0 && hasRunTime
									? { current: elapsed(days), prior: priorTime, period: previousName }
									: undefined
							}
							timeline={hasRunTime ? timeline : undefined}
							rows={
								timeline &&
								activity &&
								byDate(timeline, days, (rows) =>
									rows.length > 0 && rows.every((row) => row.elapsed === undefined)
										? null
										: sum(rows, (row) => row.elapsed ?? 0),
								)
							}
							formatValue={durationText}
						>
							<section aria-label="Review time" className="space-y-2">
								{timeShares.length > 0 && <Shares label="run time" rows={timeShares} />}
								<div className="flex flex-wrap items-center justify-between gap-x-3">
									<div className="flex flex-wrap gap-x-3 text-xs text-muted-foreground">
										{measured?.queue.medianSeconds != null && (
											<span>Median review wait {durationText(measured.queue.medianSeconds)}</span>
										)}
										{measured?.model.medianSeconds != null && (
											<span>Median model time {durationText(measured.model.medianSeconds)}</span>
										)}
									</div>
									{days.length > 0 && <CollapsibleSummary>Timing and retries</CollapsibleSummary>}
								</div>
							</section>
						</ActivityRow>
						<RunDetails days={days} />
					</Collapsible>
				)}
			</div>
			{usage.status === "ready" && models.length === 0 && (
				<p className="text-sm text-muted-foreground">No usage recorded.</p>
			)}
			{usage.status === "ready" && usage.usage.partialHistory && (
				<p className="text-sm text-muted-foreground">Earlier usage may have expired.</p>
			)}
		</section>
	);
}

const spend = (data: PeriodUsage) => sum(data.totals, (row) => row.confirmedUsd);

function spendChange(period?: PeriodUsage, previousUsage?: PeriodUsage, previousName?: string) {
	const currentSpend = period && spend(period);
	const priorSpend =
		period &&
		previousUsage &&
		!period.partialHistory &&
		!previousUsage.partialHistory &&
		previousUsage.to.getTime() === period.from.getTime() &&
		previousUsage.models.length > 0 &&
		![...previousUsage.totals, ...period.totals].some((row) => row.unmeasured > 0)
			? spend(previousUsage)
			: undefined;
	return currentSpend !== undefined && priorSpend !== undefined && previousName !== undefined
		? { current: currentSpend, prior: priorSpend, period: previousName }
		: undefined;
}
