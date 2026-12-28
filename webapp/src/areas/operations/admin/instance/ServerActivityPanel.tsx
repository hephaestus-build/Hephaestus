import { Link } from "@tanstack/react-router";
import { CircleAlertIcon, PauseIcon } from "lucide-react";
import { type ReactNode, useState } from "react";
import { CartesianGrid, Line, LineChart, XAxis, YAxis } from "recharts";

import type {
	ServerActivity,
	ServerActivityBudgetStop,
	ServerActivityConnectionFault,
	ServerActivityDay,
} from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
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
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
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
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { getProviderLabel } from "@/lib/provider/provider-labels";
import { FEWER_THAN_SMALLEST, REVIEW_FIGURE_WITHHELD } from "@/lib/small-counts";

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

export function ServerActivityPanel({ state, queue }: { state: ActivityState; queue: ReactNode }) {
	return (
		<Section level={2} title="Server activity">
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
					<CardContent className="grid gap-5 lg:grid-cols-[minmax(0,2fr)_minmax(0,1fr)]">
						<ActivityTimeline activity={state.activity} />
						<div className="space-y-5 border-t pt-4 lg:border-t-0 lg:border-l lg:pt-0 lg:pl-5">
							{queue}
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

function ActivityTimeline({ activity }: { activity: ServerActivity }) {
	const [previous, setPrevious] = useState(false);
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
				<SegmentedControl
					aria-label="Activity period"
					value={previous ? "previous" : "recent"}
					onValueChange={(period) => {
						setPrevious(period === "previous");
						setSelected(undefined);
					}}
				>
					<SegmentedControlItem value="recent">Last 7 days</SegmentedControlItem>
					<SegmentedControlItem value="previous">Previous 7 days</SegmentedControlItem>
				</SegmentedControl>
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
							label={`${stoppedForBudget ?? FEWER_THAN_SMALLEST} budget stops on ${label}`}
							active={active}
							onClick={() => setSelected(active ? undefined : { row: "budget", day: date })}
						>
							<PauseIcon className="size-3" aria-hidden />
							{stoppedForBudget}
						</IncidentMarker>
					) : (
						<span className="text-muted-foreground" key={date}>
							{stoppedForBudget === 0
								? "–"
								: (stoppedForBudget ?? (
										<>
											<span className="sr-only">{FEWER_THAN_SMALLEST}</span>
											<span aria-hidden>·</span>
										</>
									))}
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
			<p className="text-xs text-muted-foreground">
				Counts cover recorded work events and operational reviews in team workspaces with at least
				five members. Feedback counts delivery on the work. Small counts and events past their
				retention period are hidden.
			</p>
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
								<TableCell>{figure(day.incoming, REVIEW_FIGURE_WITHHELD)}</TableCell>
								<TableCell>{figure(day.reviews, FEWER_THAN_SMALLEST)}</TableCell>
								<TableCell>{figure(day.feedback, REVIEW_FIGURE_WITHHELD)}</TableCell>
								<TableCell>{figure(day.stoppedForBudget, FEWER_THAN_SMALLEST)}</TableCell>
							</TableRow>
						))}
					</TableBody>
				</Table>
			</CollapsibleContent>
		</Collapsible>
	);
}

function figure(value: number | null, missing: string) {
	return value === null ? missing : formatNumber(value);
}
