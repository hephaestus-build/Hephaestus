import type { CSSProperties } from "react";

import { useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { TriangleAlertIcon } from "lucide-react";

import {
	getReviewOverviewOptions,
	getWorkspaceOverviewOptions,
} from "@/api/@tanstack/react-query.gen";
import type {
	MentoringDeliverySummary,
	MentoringFeedbackPeriod,
	ReviewBucket,
	WorkspaceNotice,
} from "@/api/types.gen";
import { DELIVERY_STATE_DEFS } from "@/areas/reviews/vocabulary/delivery-state-defs";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { OutcomeStrip } from "@/components/practice-vocabulary/OutcomeStrip";
import { AlertRegion } from "@/components/ui/alert";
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
import { toUtcDayParam } from "@/lib/date-range-search";
import { formatUtcDayRange, formatUtcShortDay } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import { panelState } from "@/lib/panel-state";
import { connectionNoticeTitle } from "@/lib/provider/connection-notice-title";

const DAY_MS = 86_400_000;
const EVENTS = {
	reviews: "Reviews requested",
	results: "Results recorded",
	posted: "Comments posted",
} as const;

type EventName = keyof typeof EVENTS;

interface DayActivity {
	date: Date;
	reviews: number | null;
	results: number | null;
	posted: number;
	faults: WorkspaceNotice[];
}

const EVENT_KEYS = ["reviews", "results", "posted"] as const;

function daysOf(
	from: Date,
	buckets: ReadonlyMap<string, ReviewBucket>,
	posted: ReadonlyMap<string, number>,
	faults: WorkspaceNotice[],
): DayActivity[] {
	return Array.from({ length: 7 }, (_, index) => {
		const date = new Date(from.getTime() + index * DAY_MS);
		const key = toUtcDayParam(date);
		const delivery = posted.get(key) ?? 0;
		const bucket = buckets.get(key);
		return {
			date,
			reviews: bucket?.reviews ?? null,
			results: bucket?.results ?? null,
			posted: delivery,
			faults: faults.filter(({ openedAt }) => toUtcDayParam(openedAt) === key),
		};
	});
}

function total(days: DayActivity[], key: EventName): number | undefined {
	if (days.some((day) => day[key] === null)) {
		return undefined;
	}
	return days.reduce((sum, day) => sum + (day[key] ?? 0), 0);
}

function ActivityLink({
	workspaceSlug,
	from,
	to = from,
	event,
	value,
}: {
	workspaceSlug: string;
	from: Date;
	to?: Date;
	event: EventName;
	value: number;
}) {
	const firstDay = toUtcDayParam(from);
	const lastDay = toUtcDayParam(to);
	const params = { workspaceSlug };
	const label = formatNumber(value);
	if (event === "posted") {
		return (
			<InlineLink
				render={
					<Link
						to="/w/$workspaceSlug/mentoring"
						params={params}
						search={{ commentFrom: firstDay, commentTo: lastDay }}
						hash="comments-on-the-work"
					/>
				}
			>
				{label}
			</InlineLink>
		);
	}
	const search = { from: firstDay, to: lastDay, utc: true } as const;
	return (
		<InlineLink
			render={
				event === "reviews" ? (
					<Link to="/w/$workspaceSlug/admin/practices/reviews" params={params} search={search} />
				) : (
					<Link
						to="/w/$workspaceSlug/admin/practices/reviews/results"
						params={params}
						search={search}
					/>
				)
			}
		>
			{label}
		</InlineLink>
	);
}

function DailyActivity({
	workspaceSlug,
	current,
	previous,
	publicDelivery,
	outsideWeek,
	previousLabel,
}: {
	workspaceSlug: string;
	current: DayActivity[];
	previous: DayActivity[];
	publicDelivery: boolean;
	outsideWeek: WorkspaceNotice[];
	previousLabel: string;
}) {
	return (
		<div className="overflow-hidden rounded-lg border">
			{outsideWeek.length > 0 && (
				<ul
					aria-label="Connection faults outside the week shown"
					className="grid gap-1 border-b bg-muted/40 px-3 py-2 text-sm"
				>
					{outsideWeek.map((fault) => (
						<li key={connectionId(fault)} className="flex flex-wrap items-baseline gap-x-3">
							<time className="text-muted-foreground" dateTime={toUtcDayParam(fault.openedAt)}>
								{formatUtcShortDay(fault.openedAt)} · Outside this week
							</time>
							<ConnectionMarker fault={fault} />
						</li>
					))}
				</ul>
			)}
			<Table
				aria-label={
					publicDelivery
						? "Daily reviews, results and posted comments"
						: "Daily reviews and results"
				}
			>
				<TableHeader>
					<TableRow>
						<TableHead scope="col">Event</TableHead>
						{current.map((day) => (
							<TableHead
								key={toUtcDayParam(day.date)}
								scope="col"
								className={day.faults.length > 0 ? "bg-muted/40" : undefined}
							>
								{formatUtcShortDay(day.date)}
								{day.faults.map((fault) => (
									<div key={connectionId(fault)} className="text-xs">
										<ConnectionMarker fault={fault} />
									</div>
								))}
							</TableHead>
						))}
						<TableHead scope="col">Total</TableHead>
						<TableHead scope="col">
							Prior week
							<span className="block text-xs text-muted-foreground">{previousLabel}</span>
						</TableHead>
					</TableRow>
				</TableHeader>
				<TableBody>
					{EVENT_KEYS.filter((event) => publicDelivery || event !== "posted").map((event) => {
						const scale = Math.max(1, ...current.map((day) => day[event] ?? 0));
						return (
							<TableRow key={event}>
								<TableHead scope="row">{EVENTS[event]}</TableHead>
								{current.map((day) => (
									<ActivityCell
										key={toUtcDayParam(day.date)}
										workspaceSlug={workspaceSlug}
										day={day}
										event={event}
										scale={scale}
									/>
								))}
								<ActivityTotal workspaceSlug={workspaceSlug} days={current} event={event} />
								<ActivityTotal workspaceSlug={workspaceSlug} days={previous} event={event} />
							</TableRow>
						);
					})}
				</TableBody>
			</Table>
		</div>
	);
}

function ActivityTotal({
	workspaceSlug,
	days,
	event,
}: {
	workspaceSlug: string;
	days: DayActivity[];
	event: EventName;
}) {
	const count = total(days, event);
	const first = days.at(0)?.date;
	const last = days.at(-1)?.date;
	return (
		<TableCell className="tabular-nums">
			{count !== undefined && count > 0 && first !== undefined && last !== undefined ? (
				<ActivityLink
					workspaceSlug={workspaceSlug}
					from={first}
					to={last}
					event={event}
					value={count}
				/>
			) : (
				(count ?? "—")
			)}
		</TableCell>
	);
}

function ActivityCell({
	workspaceSlug,
	day,
	event,
	scale,
}: {
	workspaceSlug: string;
	day: DayActivity;
	event: EventName;
	scale: number;
}) {
	const count = day[event];
	return (
		<TableCell className="min-w-16 align-top tabular-nums">
			<div className="mb-1 flex h-10 items-end justify-center bg-muted/40" aria-hidden>
				{count !== null && count > 0 && (
					<div
						className="h-(--count-height) w-5 rounded-t-sm bg-muted-foreground"
						style={{ "--count-height": `${(count * 100) / scale}%` } satisfies CSSProperties}
					/>
				)}
			</div>
			<div className="text-center">
				{count !== null && count > 0 ? (
					<ActivityLink workspaceSlug={workspaceSlug} from={day.date} event={event} value={count} />
				) : (
					(count ?? "—")
				)}
			</div>
		</TableCell>
	);
}

const COMPARED_STATES = [
	"DELIVERED",
	"FAILED",
	"WITHHELD",
	"UNCONFIRMED",
	"READY",
	"REJECTED",
	"REPLACED",
] as const;

function periodLabel(period: MentoringFeedbackPeriod) {
	return formatUtcDayRange(period.from, new Date(period.to.getTime() - 1));
}

function DeliveryComparison({
	workspaceSlug,
	summary,
}: {
	workspaceSlug: string;
	summary: MentoringDeliverySummary;
}) {
	const outcomes = new Map(summary.publicOutcomes.map((row) => [row.state, row]));
	const periods = [
		{ label: "Last complete week", period: summary.current, column: "currentCount" },
		{ label: "Week before", period: summary.previous, column: "previousCount" },
	] as const;
	const states = COMPARED_STATES.filter((state) => outcomes.has(state));
	const changes = states.flatMap((state) => {
		const outcome = outcomes.get(state);
		const difference = (outcome?.currentCount ?? 0) - (outcome?.previousCount ?? 0);
		return difference === 0 ? [] : [{ state, difference }];
	});
	return (
		<div className="space-y-3">
			<h3 className="text-sm font-semibold">Delivery states by complete UTC week</h3>
			<p className="text-sm text-muted-foreground">
				Counts feedback prepared for the work in each week.
			</p>
			{periods.map(({ label, period, column }) => {
				const slots = states.map((state) => ({
					key: state,
					def: definitionFor(DELIVERY_STATE_DEFS, state),
					count: outcomes.get(state)?.[column] ?? 0,
					link: (
						<Link
							to="/w/$workspaceSlug/mentoring"
							params={{ workspaceSlug }}
							search={{
								from: toUtcDayParam(period.from),
								to: toUtcDayParam(new Date(period.to.getTime() - 1)),
								utc: true,
								state: [state],
							}}
							hash="feedback-history"
						/>
					),
				}));
				const range = periodLabel(period);
				return (
					<div key={column} className="space-y-1.5">
						<p className="text-sm text-muted-foreground">
							{label} · {range}
						</p>
						{slots.some(({ count }) => count > 0) ? (
							<OutcomeStrip slots={slots} label={`Delivery states for ${range} UTC`} />
						) : (
							<p className="text-sm">0 pieces of feedback prepared for the work</p>
						)}
					</div>
				);
			})}
			{changes.length > 0 && (
				<div className="space-y-1">
					<h4 className="text-sm font-medium">Change from the week before</h4>
					<ul className="flex flex-wrap gap-x-4 gap-y-1 text-sm text-muted-foreground">
						{changes.map(({ state, difference }) => (
							<li key={state}>
								<span className="font-medium text-foreground tabular-nums">
									{difference > 0 ? "+" : "−"}
									{formatNumber(Math.abs(difference))}
								</span>{" "}
								{definitionFor(DELIVERY_STATE_DEFS, state).label.toLowerCase()}
							</li>
						))}
					</ul>
				</div>
			)}
		</div>
	);
}

function connectionId({ tool, cause }: WorkspaceNotice) {
	return `mentoring-fault-${tool.toLowerCase()}-${cause.toLowerCase()}`;
}

function ConnectionMarker({ fault }: { fault: WorkspaceNotice }) {
	return (
		<InlineLink href={`#${connectionId(fault)}`} tone="action">
			<TriangleAlertIcon aria-hidden className="size-3.5 shrink-0 text-muted-foreground" />
			<span className="whitespace-normal">{connectionNoticeTitle(fault)}</span>
		</InlineLink>
	);
}

export function MentoringActivity({
	workspaceSlug,
	summary,
	publicDelivery,
}: {
	workspaceSlug: string;
	summary: MentoringDeliverySummary;
	publicDelivery: boolean;
}) {
	const path = { workspaceSlug };
	const reviews = useQuery(
		getReviewOverviewOptions({
			path,
			query: { from: summary.previous.from, to: summary.current.to },
		}),
	);
	const workspace = useQuery(getWorkspaceOverviewOptions({ path }));
	const faults = workspace.data?.integrations?.faults ?? [];
	const posted = new Map(summary.postedByDay.map(({ day, count }) => [toUtcDayParam(day), count]));
	const overview = panelState(reviews, (data) => {
		const buckets = new Map(data.buckets.map((bucket) => [toUtcDayParam(bucket.start), bucket]));
		return {
			status: "ready" as const,
			current: daysOf(summary.current.from, buckets, posted, faults),
			previous: daysOf(summary.previous.from, buckets, posted, faults),
		};
	});
	return (
		<Section
			title={`${publicDelivery ? "Review and comment activity" : "Review activity"} · Last complete week`}
			description={`${periodLabel(summary.current)} (UTC)`}
		>
			{overview.status === "loading" && <Skeleton className="h-52 w-full" />}
			{overview.status === "error" && (
				<QueryErrorAlert title="We could not load review activity" {...overview} />
			)}
			{overview.status === "ready" && (
				<DailyActivity
					workspaceSlug={workspaceSlug}
					current={overview.current}
					previous={overview.previous}
					publicDelivery={publicDelivery}
					previousLabel={periodLabel(summary.previous)}
					outsideWeek={faults.filter(
						({ openedAt }) => openedAt >= summary.current.to || openedAt < summary.current.from,
					)}
				/>
			)}
			{publicDelivery && <DeliveryComparison workspaceSlug={workspaceSlug} summary={summary} />}
			{faults.length > 0 && (
				<AlertRegion>
					<ul className="space-y-2 text-sm">
						{faults.map((fault) => (
							<li id={connectionId(fault)} key={connectionId(fault)} className="scroll-mt-24">
								<InlineLink
									render={
										<Link
											to={
												fault.tool === "SLACK"
													? "/w/$workspaceSlug/admin/integrations/slack"
													: "/w/$workspaceSlug/admin/integrations/scm"
											}
											params={path}
										/>
									}
								>
									{connectionNoticeTitle(fault)}
								</InlineLink>
								{" · First seen "}
								<RelativeTime value={fault.openedAt} />
								{fault.closedAt !== undefined && (
									<>
										{" "}
										· Resolved <RelativeTime value={fault.closedAt} />
									</>
								)}
							</li>
						))}
					</ul>
				</AlertRegion>
			)}
		</Section>
	);
}
