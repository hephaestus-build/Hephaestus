import { Link } from "@tanstack/react-router";
import {
	ActivityIcon,
	ClockIcon,
	CircleAlertIcon,
	CircleDollarSignIcon,
	MessagesSquareIcon,
	TimerIcon,
	WorkflowIcon,
} from "lucide-react";
import { useState } from "react";

import type {
	ServerActivity,
	ServerReviewDay,
	ReleaseStart,
	ServerActivityBudgetStop,
	ServerActivityConnectionFault,
	ServerActivityDay,
} from "@/api/types.gen";
import { ActivityRow } from "@/components/patterns/metrics/ActivityRow";
import { Section } from "@/components/patterns/page/Section";
import { RangeControls } from "@/components/patterns/results/RangeControls";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Card, CardContent, CardHeader, CardTitle, CardDescription } from "@/components/ui/card";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { Toggle } from "@/components/ui/toggle";
import { asDate, formatUtcShortDay } from "@/lib/dates";
import { formatCostUsd } from "@/lib/money";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { getProviderLabel } from "@/lib/provider/provider-labels";
import { stageTime } from "@/lib/review-flow";

const series = [
	{ key: "incoming", label: "Work events", icon: ActivityIcon },
	{ key: "reviews", label: "Completed reviews", icon: WorkflowIcon },
	{ key: "feedback", label: "Feedback sent on work", icon: MessagesSquareIcon },
] as const;
const DAY_MS = 86_400_000;

interface Selected {
	row: "budget" | "connection";
	day: number;
}
type ActivityState = PanelState<{ activity: ServerActivity }>;

interface ActivityProps {
	state: ActivityState;
	days?: ServerReviewDay[];
	releases?: ReleaseStart[];
}
const periods = [
	{ value: "recent", label: "Last 7 days" },
	{ value: "previous", label: "Previous 7 days" },
] as const;
const emptyHistory: ReleaseStart[] = [];
export function ServerActivityPanel({ state, days, releases = emptyHistory }: ActivityProps) {
	const [period, setPeriod] = useState<"recent" | "previous">("recent");

	return (
		<Section
			level={2}
			title="Activity"
			actions={
				<RangeControls
					options={periods}
					range={period}
					onRangeChange={setPeriod}
					updating={false}
				/>
			}
		>
			{state.status === "error" && (
				<QueryErrorAlert title="We could not load server activity" {...state} />
			)}
			{state.status === "loading" && (
				<div aria-busy="true">
					<span className="sr-only">Loading server activity…</span>
					<Skeleton className="h-52 w-full" aria-hidden />
				</div>
			)}
			{state.status === "ready" && (
				<ActivityTimeline
					key={period}
					activity={state.activity}
					previous={period === "previous"}
					releases={releases}
					reviewDays={days}
				/>
			)}
		</Section>
	);
}

function dateKey(value: Date) {
	const timestamp = asDate(value)?.getTime() ?? 0;
	return Math.floor(timestamp / DAY_MS) * DAY_MS;
}

function dayLabel(day: number) {
	return formatUtcShortDay(new Date(day));
}

function faultsDuring(day: number, faults: ServerActivityConnectionFault[]) {
	return faults.filter(
		(fault) =>
			(asDate(fault.openedAt)?.getTime() ?? Infinity) < day + DAY_MS &&
			(asDate(fault.closedAt)?.getTime() ?? Infinity) > day,
	);
}

function ActivityTimeline({
	reviewDays,
	activity,
	previous,
	releases,
}: {
	reviewDays?: ServerReviewDay[];
	activity: ServerActivity;
	previous: boolean;
	releases: ReleaseStart[];
}) {
	const [selected, setSelected] = useState<Selected>();

	const days = previous ? activity.previous : activity.current;
	const buckets = days.map((day) => {
		const date = dateKey(day.from);
		return {
			...day,
			date,
			label: dayLabel(date),
			faults: faultsDuring(date, activity.connectionFaults),
		};
	});
	const selectedDay = buckets.find(({ date }) => date === selected?.day);
	const today = dateKey(activity.asOf);
	const openedToday = activity.connectionFaults.filter(
		(fault) =>
			dateKey(fault.openedAt) === today ||
			(fault.closedAt != null && dateKey(fault.closedAt) === today),
	);
	const first = days[0]?.from;
	const last = days.at(-1)?.from;
	if (!first || !last) {
		return null;
	}
	const timeline = { from: first, to: new Date(last.getTime() + DAY_MS), bucket: "DAY" as const };
	const marks = releases.filter((r) => r.startedAt >= first && r.startedAt < timeline.to);
	const markers = marks.map((m) => (
		<span
			key={m.id}
			aria-hidden
			className="pointer-events-none absolute top-3 left-(--start) h-13 border-l border-dashed border-foreground"
			style={{
				"--start": `${(100 * ((dateKey(m.startedAt) - first.getTime()) / DAY_MS + 0.5)) / days.length}%`,
			}}
		/>
	));
	const points = buckets.map((b) => ({
		start: b.date,
		day: reviewDays?.find((d) => dateKey(d.start) === b.date),
		summary: marks
			.filter((r) => dateKey(r.startedAt) === b.date)
			.map((r) => r.version)
			.join(", "),
	}));
	const trends = [
		{ label: "Failed reviews", key: "failed", format: formatNumber, icon: CircleAlertIcon },
		{ label: "Median review time", key: "medianSeconds", format: stageTime, icon: TimerIcon },
		{ label: "Median wait", key: "waitSeconds", format: stageTime, icon: ClockIcon },
		{
			label: "Shared model cost",
			key: "confirmedUsd",
			format: formatCostUsd,
			icon: CircleDollarSignIcon,
		},
	] as const;
	const incidents = buckets.flatMap(({ date, label, faults, stoppedForBudget }) => {
		const count = faults.length;
		const budget = stoppedForBudget ?? 0;
		return [
			...(count > 0
				? [
						{
							row: "connection" as const,
							date,
							label: `${count} connection ${count === 1 ? "fault" : "faults"} on ${label}`,
						},
					]
				: []),
			...(budget > 0
				? [
						{
							row: "budget" as const,
							date,
							label: `${budget} budget ${budget === 1 ? "stop" : "stops"} on ${label}`,
						},
					]
				: []),
		];
	});
	return (
		<Card size="sm">
			<CardHeader>
				<CardTitle render={<h3>Work and feedback</h3>} />
				<CardDescription>
					{dayLabel(first.getTime())} – {dayLabel(last.getTime())} (UTC)
				</CardDescription>
				{marks.map((m) => (
					<p className="text-xs font-medium" key={m.id}>
						{dayLabel(dateKey(m.startedAt))} · Version {m.version} started
					</p>
				))}
			</CardHeader>
			<CardContent className="@container grid min-w-0 gap-4">
				<div className="divide-y">
					{series.map(({ key, label, icon }) => {
						const total = (period: ServerActivityDay[]) =>
							period.some((d) => d[key] == null)
								? null
								: period.reduce((n, d) => n + (d[key] ?? 0), 0);
						const current = total(days);
						const prior = previous ? null : total(activity.previous);
						const rows = points.map(({ start, summary }, index) => ({
							start,
							summary,
							count: days[index]?.[key] ?? null,
						}));
						return (
							<ActivityRow
								key={key}
								icon={icon}
								label={label}
								value={figure(current)}
								comparison={
									current != null && prior != null
										? { current, prior, period: "the previous 7 days" }
										: undefined
								}
								timeline={timeline}
								markers={markers}
								rows={rows}
								formatValue={formatNumber}
							>
								{key === "reviews" && !previous && <Timing activity={activity} />}
							</ActivityRow>
						);
					})}
					{reviewDays &&
						trends.map(({ label, key, format, icon }) => {
							const isSum = key === "failed" || key === "confirmedUsd";
							const rows = points.map(({ start, day, summary }) => ({
								start,
								summary,
								count: day?.[key] ?? (isSum ? 0 : null),
							}));
							const latest = [...rows].reverse().find((r) => r.count != null);
							if (latest?.count == null) {
								return null;
							}
							const total = rows.reduce((n, row) => n + (row.count ?? 0), 0);
							return (
								<ActivityRow
									key={key}
									icon={icon}
									label={label}
									value={format(isSum ? total : latest.count)}
									accessory={isSum ? undefined : dayLabel(latest.start)}
									timeline={timeline}
									markers={markers}
									rows={rows}
									formatValue={format}
									missingLabel="No samples"
								>
									{key === "medianSeconds" && (
										<span className="text-sm text-muted-foreground">
											From request to completion
										</span>
									)}
									{key === "waitSeconds" && (
										<span className="text-sm text-muted-foreground">
											From when a job was ready until it started
										</span>
									)}
									{key === "confirmedUsd" && (
										<span className="text-sm text-muted-foreground">
											{formatNumber(points.reduce((sum, p) => sum + (p.day?.calls ?? 0), 0))} model
											calls
										</span>
									)}
									{key === "confirmedUsd" &&
										points.some(({ day }) => day !== undefined && day.unmeasured > 0) && (
											<p className="text-xs text-muted-foreground">
												Some calls have no confirmed price.
											</p>
										)}
								</ActivityRow>
							);
						})}
				</div>

				{incidents.length > 0 && (
					<div className="flex flex-wrap gap-2 border-t pt-3">
						{incidents.map(({ row, date, label }) => {
							const active = selected?.day === date && selected.row === row;
							return (
								<Toggle
									key={row + date}
									size="sm"
									variant="outline"
									pressed={active}
									onPressedChange={() => setSelected(active ? undefined : { row, day: date })}
								>
									{label}
								</Toggle>
							);
						})}
					</div>
				)}
				<div hidden={selectedDay === undefined} className="space-y-2 rounded-md border p-3">
					{selected && selectedDay && (
						<>
							<p className="text-sm font-medium">
								{selected.row === "budget" ? "Reviews stopped for budget" : "Connection faults"} ·{" "}
								{selectedDay.label}
							</p>
							{selected.row === "budget" ? (
								<BudgetWorkspaces
									stops={activity.budgetStops.filter(
										(stop) => dateKey(stop.day) === selectedDay.date,
									)}
								/>
							) : (
								<FaultWorkspaces faults={selectedDay.faults} />
							)}
						</>
					)}
				</div>
				{!previous && openedToday.length > 0 && (
					<Collapsible>
						<CollapsibleSummary>Connection changes today</CollapsibleSummary>
						<CollapsibleContent>
							<FaultWorkspaces faults={openedToday} />
						</CollapsibleContent>
					</Collapsible>
				)}
				<ActivityValues days={days} />
			</CardContent>
		</Card>
	);
}

function BudgetWorkspaces({ stops }: { stops: ServerActivityBudgetStop[] }) {
	return (
		<ul className="space-y-1 text-sm">
			{stops.map((stop) =>
				stop.workspaceId === undefined ? null : (
					<li key={stop.workspaceId}>
						<InlineLink
							render={
								<Link
									to="/admin/workspaces/$workspaceId"
									params={{ workspaceId: String(stop.workspaceId) }}
									hash="budget"
								/>
							}
						>
							{stop.workspaceName} · Review budget
						</InlineLink>
					</li>
				),
			)}
		</ul>
	);
}

const REPAIR: Readonly<Record<string, string>> = {
	REPLACE_TOKEN: "Replace token",
	RECONNECT: "Reconnect",
	RESTORE_AT_PROVIDER: "Restore access",
	GRANT_WEBHOOK_ACCESS: "Grant webhook access",
	ASK_OPERATOR: "View connection",
} satisfies Record<ServerActivityConnectionFault["action"], string>;

function FaultWorkspaces({ faults }: { faults: ServerActivityConnectionFault[] }) {
	return (
		<ul className="space-y-2 text-sm">
			{faults.map((fault) => (
				<li key={`${fault.workspaceId}-${fault.kind}-${fault.cause}`}>
					<InlineLink
						render={
							<Link
								to="/admin/workspaces/$workspaceId"
								params={{ workspaceId: String(fault.workspaceId) }}
								hash={`connection-${fault.kind}`}
							/>
						}
					>
						{fault.workspaceName} · {getProviderLabel(fault.kind)}
					</InlineLink>
					<p className="text-xs text-muted-foreground">
						{fault.cause.replaceAll("_", " ").toLowerCase()} ·{" "}
						{fault.closedAt == null ? (REPAIR[fault.action] ?? "View connection") : "Recovered"}
					</p>
				</li>
			))}
		</ul>
	);
}

function ActivityValues({ days }: { days: ServerActivityDay[] }) {
	return (
		<Collapsible>
			<CollapsibleSummary>Daily counts</CollapsibleSummary>
			<CollapsibleContent>
				<Table aria-label="Daily server activity counts">
					<TableHeader>
						<TableRow>
							<TableHead scope="col">Day (UTC)</TableHead>
							{series.map(({ key, label }) => (
								<TableHead key={key} scope="col">
									{label}
								</TableHead>
							))}
							<TableHead scope="col">Budget stops</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{days.map((day) => (
							<TableRow key={dateKey(day.from)}>
								<TableHead scope="row">{dayLabel(dateKey(day.from))}</TableHead>
								<TableCell>{figure(day.incoming)}</TableCell>
								<TableCell>{figure(day.reviews)}</TableCell>
								<TableCell>{figure(day.feedback)}</TableCell>
								<TableCell>{figure(day.stoppedForBudget)}</TableCell>
							</TableRow>
						))}
					</TableBody>
				</Table>
			</CollapsibleContent>
		</Collapsible>
	);
}

function figure(value: number | null) {
	return value === null ? "No data" : formatNumber(value);
}

function Timing({ activity }: { activity: ServerActivity }) {
	const { timing, queue } = activity;
	if (timing.medianSeconds == null && (queue.heldForBudget ?? 0) === 0) {
		return null;
	}
	const parts = [
		["Waiting", timing.queueShare],
		["Preparing", timing.preparationShare],
		["Reviewing", timing.executionShare],
	] as const;
	return (
		<div className="space-y-2 text-sm tabular-nums">
			{timing.medianSeconds != null && (
				<div className="flex items-center justify-between gap-2">
					<span>
						Median time for a job completed on the first attempt
						{timing.samples != null && (
							<>
								{" "}
								({formatNumber(timing.samples)} {timing.samples === 1 ? "job" : "jobs"})
							</>
						)}
					</span>
					<strong>{stageTime(timing.medianSeconds)}</strong>
				</div>
			)}
			<dl className="flex flex-wrap gap-x-5 gap-y-1 text-xs text-muted-foreground">
				{parts.map(([name, share]) =>
					share == null ? null : (
						<div key={name}>
							<dt>{name}</dt>
							<dd className="text-sm font-medium text-foreground">{Math.round(share * 100)}%</dd>
						</div>
					),
				)}
			</dl>
			{queue.heldForBudget != null && queue.heldForBudget > 0 && (
				<p>{queue.heldForBudget} waiting for budget now</p>
			)}
		</div>
	);
}
