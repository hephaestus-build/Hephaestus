import { type ReactNode, useState } from "react";
import { OutcomeMix } from "@/areas/reviews/admin/practice-reviews/OutcomeMix";
import { feedbackLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { ReviewPerson } from "@/areas/reviews/admin/practice-reviews/ReviewPerson";
import {
	FEEDBACK_LOCATION_DEFS,
	feedbackLocationSentence,
} from "@/areas/reviews/vocabulary/feedback-location-defs";
import { WITHHOLDING_REASON_DEFS } from "@/areas/reviews/vocabulary/withholding-defs";
import { reviewedWorkIcon } from "@/components/icons/reviewed-work-icon";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import {
	reviewStopReasonSentence,
	REVIEW_STATUS_DEFS,
} from "@/components/practice-vocabulary/review-status-defs";
import { Popover, PopoverTrigger, PopoverTitle, PopoverContent } from "@/components/ui/popover";
import { durationText, formatDateTime, formatShortDay, formatTime } from "@/lib/dates";
import type { ProviderType } from "@/lib/provider/provider-terms";
import type { WorkspaceReviewActivityProps } from "./WorkspaceReviewActivity";

import { cn } from "cn";
import type { MentoringActivity, ReviewBucket, ReviewOverview } from "@/api/types.gen";
import {
	deltaPhrase,
	utcBucketLabel,
	utcBucketWindow,
} from "@/components/patterns/metrics/time-buckets";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { toUtcDayParam } from "@/lib/date-range-search";
import { isKnownItemKind, itemKindNoun } from "@/lib/item-kinds";
import { REVIEW_FIGURE_WITHHELD } from "@/lib/small-counts";

import { OVERVIEW_TYPE } from "@/areas/reviews/admin/practice-reviews/overview-type-scale";
import {
	scopeSearch,
	type OutcomeScope,
	type ReviewListTarget,
	type OutcomeSlot,
} from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import {
	REVIEW_STAGES,
	ReviewStageTile,
	type ReviewPipelineProps,
	type StageDef,
	StageSkeleton,
} from "@/areas/reviews/admin/practice-reviews/ReviewPipeline";

type CalendarProps = Pick<
	ReviewPipelineProps,
	"state" | "previous" | "previousName" | "scope" | "stages"
> &
	Pick<WorkspaceReviewActivityProps, "locations" | "recent"> & {
		workspaceSlug: string;
		provider?: ProviderType;
		activity?: MentoringActivity;
		previousActivity?: MentoringActivity;
		bucket?: number;
		onSelect?: (date: number) => void;
	};

export function WorkspaceReviewCalendar({
	activity,
	previousActivity,
	locations,
	recent,
	provider,
	state,
	previous,
	previousName,
	scope,
	stages,
	bucket,
	onSelect,
	workspaceSlug,
}: CalendarProps) {
	const [local, setLocal] = useState<number>();
	const picked = onSelect ? bucket : local;
	const setPicked = onSelect ?? setLocal;

	const busy = state.status === "loading" || state.stale;
	const available =
		stages === undefined ? REVIEW_STAGES : REVIEW_STAGES.filter(({ key }) => stages.includes(key));
	const overview = state.status === "ready" ? state.overview : undefined;
	const shown: StageDef[] = available
		.map((stage) =>
			stage.key === "feedback"
				? {
						...stage,
						title: "Feedback comments and cards",
						slots: (record: ReviewOverview, window?: OutcomeScope) =>
							stage.slots(record, window).map((slot) => {
								if (slot.key === "DELIVERED") {
									return { ...slot, label: "sent" };
								}
								if (slot.key === "WITHHELD") {
									return { ...slot, label: "not sent" };
								}
								return slot;
							}),
						noun: (count: number) =>
							count === 1 ? "feedback comment or card" : "feedback comments and cards",
					}
				: stage,
		)
		.filter(
			(stage) => !overview || busy || overview.buckets.some((row) => stage.perBucket(row) !== 0),
		);
	const showTurns = activity !== undefined && activity.turns > 0;
	const selected =
		overview?.buckets.find(({ start }) => start.getTime() === picked) ?? overview?.buckets.at(-1);
	const comparison =
		!busy && overview && previous.status === "ready"
			? alignedBuckets(overview, previous.period.overview)
			: undefined;
	return (
		<div className="@container">
			<Card size="sm">
				<CardHeader>
					<div className="flex flex-wrap items-center justify-between gap-3">
						<div className="space-y-1">
							<CardTitle>Activity by date</CardTitle>
							{comparison !== undefined && (
								<p className={OVERVIEW_TYPE.note}>
									<span className="mr-1 inline-block size-2 rounded-sm bg-muted-foreground" /> This
									period{" "}
									<span className="mx-1 inline-block h-px w-3 bg-muted-foreground/70 align-middle" />{" "}
									{previousName}
								</p>
							)}
						</div>
						{!busy && overview && selected && (
							<CalendarCases
								overview={overview}
								selected={selected}
								stages={shown}
								liveOnly={scope.liveOnly}
								activity={activity}
								workspaceSlug={workspaceSlug}
								onSelect={setPicked}
							/>
						)}
					</div>
				</CardHeader>
				<ul aria-busy={busy || undefined} aria-label="Review activity by date" className="divide-y">
					{shown.map((stage) => (
						<li key={stage.key} className="space-y-2 py-4 first:pt-0 last:pb-0">
							{overview === undefined ? (
								<StageSkeleton />
							) : (
								<ReviewStageTile
									stage={stage}
									caption={
										!busy &&
										stage.key === "reviews" && (
											<WorkKinds
												counts={overview.workKinds}
												provider={provider}
												scope={scope}
												workspaceSlug={workspaceSlug}
											/>
										)
									}
									slotAction={
										busy
											? undefined
											: (slot) => reasonAction(stage.key, slot, overview, workspaceSlug)
									}
									overview={overview}
									previous={previous}
									previousName={previousName}
									stale={busy}
									scope={scope}
									workspaceSlug={busy ? undefined : workspaceSlug}
									calendar
									showAxis={stage === shown.at(-1) && !showTurns}
									comparison={comparison?.map(stage.perBucket)}
									selected={selected?.start.getTime()}
									onSelect={busy ? undefined : setPicked}
								/>
							)}
							{!busy && stage.key === "feedback" && (
								<DeliveryPlaces
									workspaceSlug={workspaceSlug}
									scope={scope}
									locations={locations}
									recent={recent}
								/>
							)}
						</li>
					))}
					{showTurns && overview && !busy && (
						<li className="pt-4">
							<TurnActivity
								activity={activity}
								previous={previousActivity}
								previousName={previousName}
								overview={overview}
								selected={selected?.start.getTime()}
								onSelect={setPicked}
							/>
						</li>
					)}
				</ul>
			</Card>
			{busy && <span className="sr-only">Loading what the reviews did</span>}
		</div>
	);
}

function bucketDuration(row: ReviewBucket, overview: ReviewOverview) {
	const window = utcBucketWindow(row.start, overview.bucket, overview);
	return window.to.getTime() - window.from.getTime();
}

/** Use adjacent periods only when their buckets cover the same duration in the same position. */
function alignedBuckets(
	current: ReviewOverview,
	before: ReviewOverview,
): readonly ReviewBucket[] | undefined {
	if (
		current.bucket !== before.bucket ||
		current.buckets.length !== before.buckets.length ||
		current.buckets.length === 0
	) {
		return undefined;
	}
	return current.buckets.every((row, index) => {
		const previous = before.buckets[index];
		return (
			previous !== undefined && bucketDuration(row, current) === bucketDuration(previous, before)
		);
	})
		? before.buckets
		: undefined;
}

function CalendarCases({
	liveOnly,
	activity,
	stages,
	overview,
	selected,
	workspaceSlug,
	onSelect,
}: {
	stages: readonly StageDef[];
	liveOnly?: true;
	activity?: MentoringActivity;
	overview: ReviewOverview;
	selected: ReviewBucket;
	workspaceSlug: string;
	onSelect: (date: number) => void;
}) {
	const { from, to } = utcBucketWindow(selected.start, overview.bucket, overview);
	const search = scopeSearch({
		from: toUtcDayParam(from),
		to: toUtcDayParam(new Date(to.getTime() - 1)),
		utcDates: true,
		liveOnly,
	});
	const turns = activity ? turnCount(activity, from, to) : 0;
	const dates = overview.buckets.map(({ start }) => ({
		value: String(start.getTime()),
		label: utcBucketLabel(start, overview.bucket, overview),
	}));
	return (
		<div className="flex min-w-0 flex-wrap items-center gap-x-4 gap-y-2">
			<Select
				value={String(selected.start.getTime())}
				items={dates}
				onValueChange={(value) => {
					if (value !== null) {
						onSelect(Number(value));
					}
				}}
			>
				<SelectTrigger aria-label="Date in review activity">
					<SelectValue />
				</SelectTrigger>
				<SelectContent aria-label="Dates counted">
					{dates.map(({ value, label }) => (
						<SelectItem key={value} value={value}>
							{label}
						</SelectItem>
					))}
				</SelectContent>
			</Select>
			<dl className="flex flex-wrap gap-x-4 gap-y-1" aria-live="polite">
				{stages.map((stage) => {
					const count = stage.perBucket(selected);
					return (
						<div key={stage.key} className="flex gap-1">
							<dt className={count === null ? OVERVIEW_TYPE.label : "sr-only"}>{stage.title}</dt>
							<dd className={count === null ? OVERVIEW_TYPE.none : OVERVIEW_TYPE.value}>
								{count === null ? (
									REVIEW_FIGURE_WITHHELD
								) : (
									<InlineLink
										tone="action"
										aria-label={`${count} ${stage.noun(count)} for the selected date`}
										render={
											<ReviewListLink
												workspaceSlug={workspaceSlug}
												destination={{ list: stage.key, search }}
											/>
										}
									>
										{count} {stage.noun(count)}
									</InlineLink>
								)}
							</dd>
						</div>
					);
				})}
				{activity !== undefined && activity.turns > 0 && (
					<div>
						<dt className="sr-only">Mentoring</dt>
						<dd className="text-sm">
							{turns} {turns === 1 ? "turn" : "turns"}
						</dd>
					</div>
				)}
			</dl>
		</div>
	);
}

function WorkKinds({
	provider,
	counts,
	scope,
	workspaceSlug,
}: {
	counts: Record<string, number>;
	provider?: ProviderType;
	activity?: MentoringActivity;
	previousActivity?: MentoringActivity;
	scope: OutcomeScope;
	workspaceSlug?: string;
}) {
	const kinds = Object.entries(counts).sort(([, left], [, right]) => right - left);
	if (kinds.length === 0) {
		return null;
	}
	return (
		<ul
			aria-label="Reviews by kind of work"
			className={cn("flex flex-wrap gap-x-4 gap-y-1", OVERVIEW_TYPE.note)}
		>
			{kinds.map(([kind, count]) => {
				const label = `${count} ${itemKindNoun(kind, count, provider)}`;
				return (
					<li key={kind}>
						{workspaceSlug !== undefined && isKnownItemKind(kind) ? (
							<InlineLink
								render={
									<ReviewListLink
										workspaceSlug={workspaceSlug}
										destination={{
											list: "reviews",
											search: { ...scopeSearch(scope), itemKind: kind },
										}}
									/>
								}
							>
								{label}
							</InlineLink>
						) : (
							label
						)}
					</li>
				);
			})}
		</ul>
	);
}

function turnCount(activity: MentoringActivity, from: Date, to: Date) {
	return activity.days
		.filter((day) => day.operation === "TURN" && day.day >= from && day.day < to)
		.reduce((sum, day) => sum + day.amount, 0);
}

function TurnActivity({
	activity,
	previous,
	overview,
	previousName,
	selected,
	onSelect,
}: {
	activity: MentoringActivity;
	previous?: MentoringActivity;
	overview: ReviewOverview;
	previousName: string;
	selected?: number;
	onSelect: (date: number) => void;
}) {
	const days = activity.days.filter((day) => day.operation === "TURN");
	const total = (key: string) =>
		days
			.filter((day) => (day.outcome ?? "ACTIVE") === key)
			.reduce((sum, day) => sum + day.amount, 0);
	const answered = total("COMPLETED");
	const cancelled = total("CANCELLED");
	const active = total("ACTIVE");
	const passed = total("HANDED_OFF");
	const failed = activity.turns - answered - cancelled - active - passed;
	const seconds = days.reduce((sum, day) => sum + (day.response ?? 0), 0);
	const slots = [
		{ key: "answered", def: REVIEW_STATUS_DEFS.COMPLETE, count: answered, label: "answered" },
		{ key: "failed", def: REVIEW_STATUS_DEFS.FAILED, count: failed, label: "failed" },
		{ key: "handed", def: REVIEW_STATUS_DEFS.RUNNING, count: passed, label: "handed off" },
		{ key: "cancelled", def: REVIEW_STATUS_DEFS.CANCELLED, count: cancelled, label: "cancelled" },
		{ key: "active", def: REVIEW_STATUS_DEFS.RUNNING, count: active, label: "in progress" },
	].filter((slot) => slot.count > 0);
	return (
		<CardContent>
			<OutcomeMix
				total={{ count: activity.turns, missing: 0 }}
				label="Turn outcomes"
				slotAction={(slot) =>
					slot.key === "failed" ? (
						<ReasonPopover
							title="Why turns failed"
							stage="turns"
							reasons={Object.fromEntries(
								days.flatMap(({ outcome }) =>
									outcome !== undefined &&
									!["COMPLETED", "HANDED_OFF", "CANCELLED"].includes(outcome)
										? [[outcome, total(outcome)]]
										: [],
								),
							)}
						/>
					) : undefined
				}
				slots={slots}
				sideBySide
				noun={(n) => (n === 1 ? "mentoring turn" : "mentoring turns")}
				delta={previous ? deltaPhrase(activity.turns, previous.turns, previousName) : undefined}
				trailing={
					answered > 0 ? (
						<span className="text-sm tabular-nums">
							{durationText(seconds / answered)} average response
						</span>
					) : undefined
				}
			>
				<BucketBars
					name="Mentoring turns"
					rows={overview.buckets.map(({ start }) => {
						const span = utcBucketWindow(start, overview.bucket, overview);
						return { start: start.getTime(), count: turnCount(activity, span.from, span.to) };
					})}
					selected={selected}
					onSelect={onSelect}
					bucket={overview.bucket}
					span={overview}
					showAxis
					fill="var(--color-muted-foreground)"
				/>
			</OutcomeMix>
		</CardContent>
	);
}

function reasonAction(
	stage: StageDef["key"],
	slot: OutcomeSlot,
	overview: ReviewOverview,
	workspaceSlug: string,
) {
	let reasons: Record<string, number>;
	let title: string;
	if (stage === "reviews" && slot.key === "FAILED") {
		reasons = overview.failedReviews;
		title = "Why reviews failed";
	} else if (stage === "feedback" && slot.key === "FAILED") {
		reasons = overview.failedFeedback;
		title = "Why delivery failed";
	} else if (stage === "feedback" && slot.key === "WITHHELD") {
		reasons = overview.withheldFeedback;
		title = "Why feedback was withheld";
	} else {
		return;
	}
	if (Object.keys(reasons).length === 0) {
		return;
	}
	return (
		<ReasonPopover
			title={title}
			reasons={reasons}
			stage={stage}
			destination={slot.target}
			workspaceSlug={workspaceSlug}
		/>
	);
}

function reasonText(stage: StageDef["key"] | "turns", reason: string) {
	if (stage === "reviews") {
		return reviewStopReasonSentence(reason);
	}
	if (stage === "turns") {
		switch (reason) {
			case "NOT_STARTED": {
				return "The turn waited too long to start.";
			}
			case "ATTEMPTS_EXHAUSTED": {
				return "The turn ran out of retries.";
			}
			case "DEADLINE": {
				return "The turn timed out.";
			}
			case "AUTHORITY_CHANGED": {
				return "Access changed during the turn.";
			}
			case "FAILED": {
				return "The turn failed without a more specific reason.";
			}
			default: {
				return reason.replaceAll("_", " ").toLowerCase();
			}
		}
	}
	return definitionFor(
		WITHHOLDING_REASON_DEFS,
		reason,
		reason === "REJECTED" ? "Rejected before delivery." : "No reason recorded.",
	);
}

function ReasonPopover({
	reasons,
	title,
	stage,
	destination,
	workspaceSlug,
	children,
	className,
}: {
	reasons: Record<string, number>;
	title: string;
	stage: StageDef["key"] | "turns";
	destination?: ReviewListTarget;
	workspaceSlug?: string;
	children?: ReactNode;
	className?: string;
}) {
	return (
		<Popover>
			<PopoverTrigger className={className}>{children}</PopoverTrigger>
			<PopoverContent className="space-y-3">
				<PopoverTitle>{title}</PopoverTitle>
				<ul className="space-y-2 text-sm">
					{Object.entries(reasons).map(([reason, count]) => (
						<li key={reason} className="flex items-baseline gap-2">
							<span className="font-medium tabular-nums">{count}</span>
							{reasonText(stage, reason)}
						</li>
					))}
				</ul>
				{destination && workspaceSlug !== undefined && (
					<InlineLink
						tone="action"
						render={<ReviewListLink workspaceSlug={workspaceSlug} destination={destination} />}
					>
						{stage === "reviews" ? "View reviews" : "View feedback"}
					</InlineLink>
				)}
			</PopoverContent>
		</Popover>
	);
}

/** A delivery can contain multiple comments. The location filter counts the delivery once. */
function DeliveryPlaces({
	workspaceSlug,
	scope,
	locations,
	recent,
}: Pick<CalendarProps, "workspaceSlug" | "scope" | "locations" | "recent">) {
	if (!locations) {
		return null;
	}
	if (locations.status === "error") {
		return (
			<CardContent>
				<QueryErrorAlert {...locations} title="We could not load delivery destinations" />
			</CardContent>
		);
	}
	if (locations.status === "loading") {
		return (
			<CardContent>
				<p role="status" className="text-sm text-muted-foreground">
					Loading delivery destinations…
				</p>
			</CardContent>
		);
	}
	const places = ["GITHUB", "GITLAB", "PRACTICE_PAGES", "OTHER_WORK"] as const;
	const label = {
		GITHUB: "posted on GitHub",
		GITLAB: "posted on GitLab",
		PRACTICE_PAGES: "added to practice pages",
		OTHER_WORK: "posted on work",
	};
	const examples = recent?.flatMap((row) =>
		row.location !== "CONVERSATION" && row.location !== "PRACTICE_PAGES" && row.item !== null
			? [{ ...row, item: row.item }]
			: [],
	);
	return (
		<CardContent className="space-y-2">
			<ul aria-label="Where deliveries went" className="flex flex-wrap gap-x-4 gap-y-2 text-sm">
				{places.map((location) => {
					const count = locations.counts.find((row) => row.reason === location)?.count;
					if (count === undefined || count === 0) {
						return null;
					}
					const Icon = definitionFor(FEEDBACK_LOCATION_DEFS, location).icon;
					return (
						<li key={location}>
							<InlineLink
								tone="action"
								render={
									<ReviewListLink
										workspaceSlug={workspaceSlug}
										destination={{
											list: "feedback",
											search: { ...scopeSearch(scope), state: ["DELIVERED"], location },
										}}
									/>
								}
							>
								<Icon aria-hidden className="size-3.5" /> {count} {label[location]}
							</InlineLink>
						</li>
					);
				})}
			</ul>
			{examples && examples.length > 0 && (
				<div className="space-y-1">
					<p className={OVERVIEW_TYPE.note}>Recent comments</p>
					<ul aria-label="Recent comments" className="divide-y">
						{examples.map(({ id, item, person, location, deliveredAt }) => {
							const Icon = reviewedWorkIcon(item.kind, item.provider ?? undefined);
							const reference = feedbackLocationSentence(location, item);
							const title =
								item.title != null && item.title !== item.label ? item.title : undefined;
							return (
								<li
									key={id}
									className="grid grid-cols-[minmax(0,1fr)_auto] items-center gap-x-4 gap-y-1 py-2 text-sm @xl:grid-cols-[minmax(0,1fr)_12rem_8rem]"
								>
									<InlineLink
										className="min-w-0"
										tone="action"
										aria-label={title ? `${reference} · ${title}` : reference}
										render={<DetailStackLink entry={feedbackLevel(id)} single />}
									>
										<Icon aria-hidden className="size-3.5 shrink-0" />
										<span className="truncate">
											{item.label}
											{title !== undefined && <> · {title}</>}
										</span>
									</InlineLink>
									<div className="col-start-1 row-start-2 min-w-0 @xl:col-start-2 @xl:row-start-1">
										<ReviewPerson person={person} />
									</div>
									{deliveredAt !== null && (
										<time
											className="col-start-2 row-start-1 text-right text-xs text-muted-foreground tabular-nums @xl:col-start-3"
											dateTime={deliveredAt.toISOString()}
											title={formatDateTime(deliveredAt)}
										>
											{formatShortDay(deliveredAt)} · {formatTime(deliveredAt)}
										</time>
									)}
								</li>
							);
						})}
					</ul>
				</div>
			)}
		</CardContent>
	);
}
