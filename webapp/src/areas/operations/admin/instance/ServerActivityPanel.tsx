import { Link } from "@tanstack/react-router";
import { CircleAlertIcon, PauseIcon } from "lucide-react";
import { type ReactNode, useState } from "react";
import { CartesianGrid, Line, LineChart, ReferenceLine, XAxis, YAxis } from "recharts";

import type {
	ServerActivity,
	ServerReviewDay,
	ReleaseStart,
	ServerActivityBudgetStop,
	ServerActivityConnectionFault,
	ServerActivityDay,
} from "@/api/types.gen";
import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import { Section } from "@/components/patterns/page/Section";
import { RangeControls } from "@/components/patterns/results/RangeControls";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Card, CardContent } from "@/components/ui/card";
import {
	ChartContainer,
	type ChartConfig,
	ChartTooltip,
	ChartTooltipContent,
} from "@/components/ui/chart";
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

const SERIES = {
	incoming: {
		label: "Work events",
		color: "var(--color-chart-1)",
		dash: undefined,
		mark: "border-solid",
	},
	reviews: {
		label: "Reviews finished",
		color: "var(--color-chart-2)",
		dash: "5 2",
		mark: "border-dashed",
	},
	feedback: {
		label: "Feedback sent",
		color: "var(--color-chart-3)",
		dash: "2 2",
		mark: "border-dotted",
	},
} satisfies ChartConfig & Record<string, { dash?: string; mark: string }>;

const series = (["incoming", "reviews", "feedback"] as const).map((key) => ({
	key,
	...SERIES[key],
}));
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
				<Card>
					<CardContent className="@container">
						<div className="grid gap-6 @3xl:grid-cols-[minmax(0,1.3fr)_minmax(0,1fr)]">
							<ActivityTimeline
								key={period}
								activity={state.activity}
								previous={period === "previous"}
								releases={releases}
							/>
							<div className="min-w-0 space-y-4">
								{days && (
									<Trends
										days={days}
										period={
											period === "previous" ? state.activity.previous : state.activity.current
										}
										releases={releases}
									/>
								)}
								{period === "recent" && <Timing activity={state.activity} />}
							</div>
						</div>
					</CardContent>
				</Card>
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
	activity,
	previous,
	releases,
}: {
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
	const ceiling = Math.max(
		4,
		...[...activity.current, ...activity.previous].flatMap((day) =>
			series.map(({ key }) => day[key] ?? 0),
		),
	);
	const selectedDay = buckets.find(({ date }) => date === selected?.day);
	const today = dateKey(activity.asOf);
	const openedToday = activity.connectionFaults.filter(
		(fault) =>
			dateKey(fault.openedAt) === today ||
			(fault.closedAt != null && dateKey(fault.closedAt) === today),
	);
	const start = buckets[0]?.label;
	const end = buckets.at(-1)?.label;

	return (
		<div className="min-w-0 space-y-3">
			<div className="flex flex-wrap items-center justify-between gap-2">
				<p className="text-sm font-medium">
					{start} – {end} (UTC)
				</p>
			</div>
			<ul
				aria-label="Activity series"
				className="flex flex-wrap gap-x-3 gap-y-1 text-xs text-muted-foreground"
			>
				{series.map(({ key, label, mark, color }) => (
					<li className="flex items-center gap-1.5" key={key}>
						<span
							aria-hidden
							className={`w-4 border-t-2 border-(--line) ${mark}`}
							style={{ "--line": color }}
						/>
						{label}
					</li>
				))}
			</ul>
			<ChartContainer config={SERIES} className="aspect-auto h-44 w-full">
				<LineChart
					data={buckets}
					margin={{ top: 8, right: 0, bottom: 1, left: 0 }}
					title={
						previous
							? "Server activity, previous seven days"
							: "Server activity, last seven complete days"
					}
				>
					<CartesianGrid vertical={false} />
					{releases
						.filter((release) => buckets.some((b) => b.date === dateKey(release.startedAt)))
						.map((release) => (
							<ReferenceLine
								key={release.id}
								x={dayLabel(dateKey(release.startedAt))}
								stroke="var(--muted-foreground)"
								strokeDasharray="3 2"
							/>
						))}
					<XAxis dataKey="label" scale="band" hide />
					<YAxis
						width={48}
						domain={[0, ceiling]}
						allowDecimals={false}
						tickLine={false}
						axisLine={false}
						tickFormatter={(value: number) => formatNumber(value)}
					/>
					<ChartTooltip content={<ChartTooltipContent />} />
					{series.map(({ key, dash }) => (
						<Line
							key={key}
							type="linear"
							dataKey={key}
							stroke={`var(--series-${key})`}
							strokeDasharray={dash}
							strokeWidth={2}
							isAnimationActive={false}
						/>
					))}
				</LineChart>
			</ChartContainer>
			<div className="grid grid-cols-[3rem_repeat(7,minmax(0,1fr))] items-center gap-y-2 text-center text-xs">
				<span aria-hidden />
				{buckets.map(({ date, label }) => (
					<time
						key={date}
						dateTime={new Date(date).toISOString()}
						aria-label={label}
						className="text-muted-foreground tabular-nums"
					>
						{new Date(date).getUTCDate()}
					</time>
				))}
				<span className="text-left text-muted-foreground">Budget</span>
				{buckets.map(({ date, label, stoppedForBudget }) => {
					const affected = activity.budgetStops.filter((stop) => dateKey(stop.day) === date);
					const active = selected?.row === "budget" && selected.day === date;
					return affected.length > 0 ? (
						<IncidentMarker
							key={date}
							label={`${stoppedForBudget ?? "Unknown"} budget stops on ${label}`}
							active={active}
							onClick={() => setSelected(active ? undefined : { row: "budget", day: date })}
						>
							<PauseIcon className="size-3" aria-hidden />
							{stoppedForBudget}
						</IncidentMarker>
					) : (
						<span className="text-muted-foreground" key={date}>
							{stoppedForBudget ?? "–"}
						</span>
					);
				})}
				<span className="text-left text-muted-foreground">Faults</span>
				{buckets.map(({ date, label, faults }) => {
					const active = selected?.row === "connection" && selected.day === date;
					return faults.length === 0 ? (
						<span className="text-muted-foreground" key={date}>
							–
						</span>
					) : (
						<IncidentMarker
							key={date}
							label={`${faults.length} connection ${faults.length === 1 ? "fault" : "faults"} on ${label}`}
							active={active}
							onClick={() => setSelected(active ? undefined : { row: "connection", day: date })}
						>
							<CircleAlertIcon className="size-3" aria-hidden />
							{faults.length}
						</IncidentMarker>
					);
				})}
			</div>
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
		</div>
	);
}

function IncidentMarker({
	label,
	active,
	onClick,
	children,
}: {
	label: string;
	active: boolean;
	onClick: () => void;
	children: ReactNode;
}) {
	return (
		<Toggle
			variant="quiet"
			size="icon-sm"
			className="mx-auto"
			aria-label={label}
			pressed={active}
			onPressedChange={onClick}
		>
			<span className="flex items-center gap-0.5 text-destructive">{children}</span>
		</Toggle>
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
	const parts = [
		["Waiting", timing.queueShare],
		["Preparing", timing.preparationShare],
		["Reviewing", timing.executionShare],
	] as const;
	return (
		<div className="space-y-2 border-t pt-3 text-sm tabular-nums">
			{timing.medianSeconds != null && (
				<div className="flex items-center justify-between gap-2">
					<span>Median job time</span>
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
				{timing.samples != null && (
					<div>
						<dt>First attempts</dt>
						<dd className="text-sm font-medium text-foreground">{timing.samples}</dd>
					</div>
				)}
			</dl>
			{queue.heldForBudget != null && queue.heldForBudget > 0 && (
				<p>{queue.heldForBudget} waiting for budget now</p>
			)}
		</div>
	);
}

function Trends({
	days,
	period,
	releases,
}: {
	days: ServerReviewDay[];
	period: ServerActivityDay[];
	releases: ReleaseStart[];
}) {
	const first = period.at(0)?.from;
	const last = period.at(-1)?.from;
	if (!first || !last) {
		return null;
	}
	const span = { from: first, to: new Date(last.getTime() + DAY_MS) };
	const marks = releases.filter((r) => r.startedAt >= first && r.startedAt < span.to);
	const byDay = period.map(({ from }) => ({
		start: from.getTime(),
		day: days.find((d) => dateKey(d.start) === dateKey(from)),
	}));
	const metrics = [
		{ label: "Failed reviews", key: "failed", format: formatNumber },
		{ label: "Median review time", key: "medianSeconds", format: stageTime },
		{ label: "Median wait", key: "waitSeconds", format: stageTime },
		{ label: "Shared model cost", key: "confirmedUsd", format: formatCostUsd },
	] as const;
	return (
		<div className="space-y-2 text-sm tabular-nums">
			{marks.map((m) => (
				<p className="text-xs font-medium" key={m.id}>
					{dayLabel(dateKey(m.startedAt))} · Version {m.version} started
				</p>
			))}
			{metrics.map(({ label, key, format }) => {
				const amounts = byDay.map(({ start, day }) => ({
					start,
					count: day?.[key] ?? (key === "failed" || key === "confirmedUsd" ? 0 : null),
					summary: marks
						.filter((r) => dateKey(r.startedAt) === start)
						.map((r) => r.version)
						.join(", "),
				}));
				if (amounts.every((a) => a.count === null)) {
					return null;
				}
				const total = amounts.reduce((sum, a) => sum + (a.count ?? 0), 0);
				return (
					<div key={key} className="grid grid-cols-[7rem_minmax(0,1fr)] items-center gap-3">
						<div className="text-xs text-muted-foreground">
							{label}
							{(key === "failed" || key === "confirmedUsd") && (
								<strong className="block text-base text-foreground">{format(total)}</strong>
							)}
						</div>
						<div className="relative min-w-0">
							<BucketBars
								name={label}
								rows={amounts}
								span={span}
								bucket="DAY"
								fill={key === "failed" ? "var(--destructive)" : "var(--muted-foreground)"}
								withheldLabel="No samples"
								formatValue={format}
								inspectable
								showAxis={false}
							/>
							{marks.map((m) => (
								<span
									key={m.id}
									aria-hidden
									className="pointer-events-none absolute top-3 left-(--start) h-13 border-l border-dashed border-foreground"
									style={{
										"--start": `${(100 * ((dateKey(m.startedAt) - first.getTime()) / DAY_MS + 0.5)) / period.length}%`,
									}}
								/>
							))}
						</div>
					</div>
				);
			})}
			{byDay.some(({ day }) => day !== undefined && day.unmeasured > 0) && (
				<p className="text-xs text-muted-foreground">Some calls have no confirmed price.</p>
			)}
		</div>
	);
}
