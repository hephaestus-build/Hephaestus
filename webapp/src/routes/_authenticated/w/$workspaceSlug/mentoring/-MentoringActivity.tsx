import type { CSSProperties } from "react";

import { useQuery } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";

import {
	getReviewOverviewOptions,
	getWorkspaceOverviewOptions,
} from "@/api/@tanstack/react-query.gen";
import type { MentoringDeliverySummary, ReviewBucket, WorkspaceNotice } from "@/api/types.gen";
import { DELIVERY_STATE_DEFS } from "@/areas/reviews/vocabulary/delivery-state-defs";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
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
	fault: boolean;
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
			fault: faults.some(
				({ openedAt, closedAt }) =>
					openedAt.getTime() < date.getTime() + DAY_MS &&
					(closedAt === undefined || closedAt.getTime() >= date.getTime()),
			),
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
}: {
	workspaceSlug: string;
	current: DayActivity[];
	previous: DayActivity[];
	publicDelivery: boolean;
}) {
	return (
		<Table
			aria-label={
				publicDelivery ? "Daily reviews, results and posted comments" : "Daily reviews and results"
			}
		>
			<TableHeader>
				<TableRow>
					<TableHead scope="col">Event</TableHead>
					{current.map((day) => (
						<TableHead
							key={toUtcDayParam(day.date)}
							scope="col"
							className={day.fault ? "bg-muted" : undefined}
						>
							{formatUtcShortDay(day.date)}
							{day.fault && (
								<span className="block text-xs text-muted-foreground">Connection problem</span>
							)}
						</TableHead>
					))}
					<TableHead scope="col">Total</TableHead>
					<TableHead scope="col">Prior week</TableHead>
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
						className="h-(--count-height) w-5 rounded-t-sm bg-primary"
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

function DeliveryComparison({
	workspaceSlug,
	summary,
}: {
	workspaceSlug: string;
	summary: MentoringDeliverySummary;
}) {
	const outcomes = new Map(summary.publicOutcomes.map((row) => [row.state, row]));
	const periods = [
		{ period: summary.current, column: "currentCount" },
		{ period: summary.previous, column: "previousCount" },
	] as const;
	if (outcomes.size === 0) {
		return (
			<p className="text-sm text-muted-foreground">
				No feedback on the work was prepared in these weeks.
			</p>
		);
	}
	return (
		<Table aria-label="Public feedback by delivery state">
			<TableHeader>
				<TableRow>
					<TableHead scope="col">Delivery state</TableHead>
					{periods.map(({ period, column }) => (
						<TableHead key={column} scope="col">
							{formatUtcDayRange(period.from, new Date(period.to.getTime() - 1))}
						</TableHead>
					))}
				</TableRow>
			</TableHeader>
			<TableBody>
				{COMPARED_STATES.filter((state) => outcomes.has(state)).map((state) => (
					<TableRow key={state}>
						<TableHead scope="row">{definitionFor(DELIVERY_STATE_DEFS, state).label}</TableHead>
						{periods.map(({ period, column }) => {
							const count = outcomes.get(state)?.[column] ?? 0;
							return (
								<TableCell key={column} className="tabular-nums">
									{count === 0 ? (
										0
									) : (
										<InlineLink
											render={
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
											}
										>
											{formatNumber(count)}
										</InlineLink>
									)}
								</TableCell>
							);
						})}
					</TableRow>
				))}
			</TableBody>
		</Table>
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
			title={publicDelivery ? "From reviews to comments" : "Review activity"}
			description={`${formatUtcDayRange(summary.current.from, new Date(summary.current.to.getTime() - 1))} · UTC`}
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
				/>
			)}
			{publicDelivery && <DeliveryComparison workspaceSlug={workspaceSlug} summary={summary} />}
			{faults.length > 0 && (
				<AlertRegion>
					<ul className="space-y-2 text-sm">
						{faults.map((fault) => (
							<li key={`${fault.tool}/${fault.cause}`}>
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
