import { cn } from "cn";
import {
	MessagesSquareIcon,
	FlaskConicalIcon,
	MessageCircleIcon,
	PenLineIcon,
	ArrowRightIcon,
} from "lucide-react";
import type { ReactNode } from "react";
import type {
	MentoringActivity,
	ReviewBucket,
	ReviewOverview,
	WorkspaceRunDay,
} from "@/api/types.gen";
import {
	markedIncorrectSlot,
	reviewSlots,
	scopeSearch,
	type OutcomeSlot,
	type OutcomeScope,
} from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import {
	REVIEW_STAGES,
	type ReviewPipelineProps,
} from "@/areas/reviews/admin/practice-reviews/ReviewPipeline";
import { DELIVERY_STATE_DEFS } from "@/areas/reviews/vocabulary/delivery-state-defs";
import { FEEDBACK_LOCATION_DEFS } from "@/areas/reviews/vocabulary/feedback-location-defs";
import { WITHHOLDING_REASON_DEFS } from "@/areas/reviews/vocabulary/withholding-defs";
import { utcBucketWindow } from "@/components/patterns/metrics/time-buckets";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, statusToneClass } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import {
	OWN_REVIEW_STATUS_DEFS as statuses,
	reviewStopReasonSentence,
} from "@/components/practice-vocabulary/review-status-defs";
import { InlineLink } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";

import { Skeleton } from "@/components/ui/skeleton";
import { Spinner } from "@/components/ui/spinner";
import { toUtcDayParam } from "@/lib/date-range-search";
import { durationText } from "@/lib/dates";
import { isKnownItemKind, itemKindNoun, itemKindIcon } from "@/lib/item-kinds";
import { exactCount, sumText } from "@/lib/small-counts";
import { ActivityRow, type Timeline } from "./ActivityRow";
import type { WorkspaceReviewActivityProps } from "./WorkspaceReviewActivity";

type CalendarProps = Pick<ReviewPipelineProps, "previous" | "previousName" | "scope" | "stages"> &
	Pick<
		WorkspaceReviewActivityProps,
		"workspaceSlug" | "provider" | "locations" | "withheldLocations" | "previousActivity"
	> & {
		activity?: MentoringActivity;
		timeline?: Timeline;
		state: WorkspaceReviewActivityProps["overview"];
	};

const registries = { reviews: statuses, results: OUTCOME_DEFS, feedback: DELIVERY_STATE_DEFS };
function dayDetails(
	bucket: ReviewBucket,
	key: keyof typeof registries,
	provider: CalendarProps["provider"],
) {
	const counts = bucket.breakdown?.[key];
	if (!counts) {
		return {};
	}
	const outcomes = Object.entries(counts)
		.filter(([, n]) => n > 0)
		.map(([state, count]) => {
			const def = definitionFor(registries[key], state);
			return {
				key: state,
				label: def.label.toLowerCase(),
				def,
				Icon: state === "RUNNING" ? Spinner : def.icon,
				count,
			};
		});
	const kinds =
		key === "reviews"
			? Object.entries(bucket.breakdown?.workKinds ?? {}).filter(([, count]) => count > 0)
			: [];
	const work = kinds.map(([kind, count]) => ({
		kind,
		Icon: itemKindIcon(kind),
		label: `${count} ${itemKindNoun(kind, count, provider)}`,
	}));
	return {
		attention: {
			failed: counts.FAILED ?? 0,
			warning:
				(counts.WITHHELD ?? 0) +
				(counts.REJECTED ?? 0) +
				(counts.NOT_MET ?? 0) +
				(counts.PARTIAL ?? 0),
		},
		summary: [
			...outcomes.map((row) => `${row.count} ${row.label}`),
			...work.map((row) => row.label),
		].join(", "),
		detail: (
			<div className="space-y-1">
				<div className="flex flex-wrap gap-x-3 gap-y-1">
					{outcomes.map(({ key: state, count, label, def, Icon }) => (
						<span key={state} className="inline-flex items-center gap-1">
							<Icon aria-hidden className={cn("size-3.5", statusToneClass(def.badgeVariant))} />
							{count} {label}
						</span>
					))}
				</div>
				{work.length > 0 && (
					<div className="flex flex-wrap gap-x-3 gap-y-1">
						{work.map(({ kind, Icon, label }) => (
							<span key={kind} className="inline-flex items-center gap-1">
								<Icon aria-hidden className="size-3.5" />
								{label}
							</span>
						))}
					</div>
				)}
			</div>
		),
	};
}

function Outcomes({
	slots,
	label,
	workspaceSlug,
	places,
	hints,
}: {
	hints?: Record<string, ReactNode>;
	places?: Record<string, ReactNode>;
	slots: OutcomeSlot[];
	label: string;
	workspaceSlug?: string;
}) {
	return (
		<ul aria-label={label} className={places ? "grid gap-1" : "flex flex-wrap gap-x-4 gap-y-1"}>
			{slots
				.filter((slot) => slot.count > 0 || (slot.missing ?? 0) > 0)
				.map(({ key, def, label: word, count, missing, target }) => {
					const Icon = key === "RUNNING" ? Spinner : def.icon;
					const body = (
						<>
							<Icon
								aria-hidden
								className={cn("size-3.5 shrink-0", statusToneClass(def.badgeVariant))}
							/>
							{(missing ?? 0) > 0 ? "—" : count} {word}
						</>
					);
					const link =
						target && workspaceSlug !== undefined && (missing ?? 0) === 0 ? (
							<InlineLink
								tone="action"
								render={<ReviewListLink workspaceSlug={workspaceSlug} destination={target} />}
							>
								{body}
							</InlineLink>
						) : null;
					const hint = hints?.[key];
					return (
						<li
							key={key}
							className={
								places
									? "grid min-h-6 items-center gap-x-2 gap-y-1 @xl:grid-cols-[8rem_1fr]"
									: "inline-flex min-h-6 items-center gap-1.5"
							}
						>
							{link && hint != null ? (
								<Tooltip type="description">
									<TooltipTrigger render={link} />
									<TooltipContent>{hint}</TooltipContent>
								</Tooltip>
							) : (
								(link ?? body)
							)}
							{places?.[key]}
						</li>
					);
				})}
		</ul>
	);
}

function reasonHint(reasons: Record<string, number>, review = false) {
	const rows = Object.entries(reasons).sort(([, a], [, b]) => b - a);
	if (rows.length === 0) {
		return null;
	}
	return rows.slice(0, 3).map(([key, n]) => (
		<span className="block" key={key}>
			{n} ·{" "}
			{review
				? reviewStopReasonSentence(key)
				: definitionFor(
						WITHHOLDING_REASON_DEFS,
						key,
						key === "REJECTED" ? "Rejected before delivery." : "No reason recorded.",
					)}
		</span>
	));
}

function WorkKinds({
	counts,
	provider,
	workspaceSlug,
	scope,
}: Pick<CalendarProps, "provider" | "workspaceSlug" | "scope"> & {
	counts: Record<string, number>;
}) {
	const kinds = Object.entries(counts)
		.filter(([, n]) => n > 0)
		.sort(([, a], [, b]) => b - a);
	if (kinds.length === 0) {
		return null;
	}
	return (
		<ul
			aria-label="Reviews by kind of work"
			className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-muted-foreground"
		>
			{kinds.map(([kind, count]) => {
				const Icon = itemKindIcon(kind);
				const label = `${count} ${itemKindNoun(kind, count, provider)}`;
				const content = (
					<>
						<Icon aria-hidden className="size-3.5 shrink-0" />
						{count}
						<span className="sr-only"> {itemKindNoun(kind, count, provider)}</span>
					</>
				);
				return (
					<li key={kind}>
						{isKnownItemKind(kind) ? (
							<Tooltip type="description">
								<TooltipTrigger
									render={
										<InlineLink
											tone="action"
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
											{content}
										</InlineLink>
									}
								/>
								<TooltipContent>{label}</TooltipContent>
							</Tooltip>
						) : (
							content
						)}
					</li>
				);
			})}
		</ul>
	);
}

function Places({
	locations,
	workspaceSlug,
	scope,
	held = false,
}: Pick<CalendarProps, "locations" | "scope" | "workspaceSlug"> & { held?: boolean }) {
	if (!locations) {
		return null;
	}
	if (locations.status === "error") {
		return <QueryErrorAlert {...locations} title="We could not load feedback destinations" />;
	}
	if (locations.status === "loading") {
		return <Skeleton className="h-5 w-48" />;
	}
	const labels = {
		GITHUB: "GitHub",
		GITLAB: "GitLab",
		PRACTICE_PAGES: "Practice pages",
		OTHER_WORK: "Other work",
	} as const;
	const where = held ? "Withheld" : "Delivered";
	return (
		<ul
			aria-label={`${where} by destination`}
			className="flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-muted-foreground"
		>
			{(["GITHUB", "GITLAB", "PRACTICE_PAGES", "OTHER_WORK"] as const).map((location) => {
				const n = locations.counts.find((row) => row.reason === location)?.count;
				if (n === undefined || n === 0) {
					return null;
				}
				const Icon = FEEDBACK_LOCATION_DEFS[location].icon;
				return (
					<li key={location}>
						<InlineLink
							tone="action"
							aria-label={`${n} ${labels[location]} ${where.toLowerCase()}`}
							render={
								<ReviewListLink
									workspaceSlug={workspaceSlug}
									destination={{
										list: "feedback",
										search: {
											...scopeSearch(scope),
											state: held ? ["WITHHELD", "REJECTED"] : ["DELIVERED"],
											location,
										},
									}}
								/>
							}
						>
							<Icon aria-hidden className="size-3.5" />
							{n} {labels[location]}
						</InlineLink>
					</li>
				);
			})}
		</ul>
	);
}

function Practices({
	overview,
	scope,
	workspaceSlug,
}: {
	overview: ReviewOverview;
	scope: OutcomeScope;
	workspaceSlug: string;
}) {
	const practices = overview.practices
		.flatMap((p) => {
			const n = p.results?.notMet;
			return n != null && n > 0 ? [{ ...p, n }] : [];
		})
		.sort((a, b) => b.n - a.n || a.practiceName.localeCompare(b.practiceName));
	if (practices.length === 0) {
		return null;
	}
	const Icon = OUTCOME_DEFS.NOT_MET.icon;
	const more = practices.slice(2);
	return (
		<ul aria-label="Practices not met" className="flex flex-wrap gap-x-4 gap-y-1 text-xs">
			{practices.slice(0, 2).map((p) => (
				<li key={p.practiceSlug} className="min-w-0 wrap-anywhere">
					<InlineLink
						tone="action"
						render={
							<ReviewListLink
								workspaceSlug={workspaceSlug}
								destination={{
									list: "results",
									search: {
										...scopeSearch(scope),
										practiceSlug: [p.practiceSlug],
										outcome: ["NOT_MET"],
									},
								}}
							/>
						}
					>
						<Icon
							aria-hidden
							className={cn(
								"size-3.5 shrink-0",
								statusToneClass(OUTCOME_DEFS.NOT_MET.badgeVariant),
							)}
						/>
						<span>
							{p.n} <span className="sr-only">not met · </span>
							{p.practiceName}
						</span>
					</InlineLink>
				</li>
			))}
			{more.length > 0 && (
				<li>
					<InlineLink
						tone="count"
						render={
							<ReviewListLink
								workspaceSlug={workspaceSlug}
								destination={{
									list: "results",
									search: { ...scopeSearch(scope), outcome: ["NOT_MET"] },
								}}
							/>
						}
					>
						All {practices.length} practices
					</InlineLink>
				</li>
			)}
		</ul>
	);
}

const countRuns = (days: WorkspaceRunDay[]) => days.reduce((n, day) => n + day.amount, 0);
function runSlots(rows: WorkspaceRunDay[], replies = false): OutcomeSlot[] {
	const completed = countRuns(rows.filter((day) => day.outcome === "COMPLETED"));
	const answer = completed === 1 ? "answer" : "answers";
	const defs = [
		["QUEUED", statuses.QUEUED, "waiting"],
		["LEASED", statuses.RUNNING, "running"],
		["COMPLETED", statuses.COMPLETE, replies ? answer : "completed"],
		[
			"HANDED_OFF",
			{ ...statuses.PARTIAL, icon: ArrowRightIcon, badgeVariant: "secondary" },
			"continued in another run",
		],
		["CANCELLED", statuses.CANCELLED, "cancelled"],
		["FAILED", statuses.FAILED, "failed"],
		["ATTEMPTS_EXHAUSTED", statuses.FAILED, "failed after retries"],
		["NOT_STARTED", statuses.FAILED, "waited too long"],
		["DEADLINE", statuses.FAILED, "timed out"],
		["AUTHORITY_CHANGED", statuses.CANCELLED, "stopped after access changed"],
	] as const;
	return defs.map(([key, def, word]) => ({
		key: key === "LEASED" ? "RUNNING" : key,
		def,
		label: word,
		count: countRuns(rows.filter((day) => (day.outcome ?? day.state) === key)),
	}));
}

function runDays(timeline: Timeline, rows: WorkspaceRunDay[], mentor: boolean) {
	return timeline.buckets.map(({ start }) => {
		const { from, to } = utcBucketWindow(start, timeline.bucket, timeline);
		const runs = rows.filter(({ day }) => day >= from && day < to);
		const slots = runSlots(runs).filter((s) => s.count > 0);
		const feedback = countRuns(runs.filter((r) => r.operation === "FEEDBACK"));
		const count = countRuns(runs);
		const kinds =
			mentor && count > 0
				? [`${feedback} for feedback`, `${count - feedback} in conversations`]
				: [];
		return {
			start: start.getTime(),
			count,
			attention: {
				failed: slots.filter((s) => s.def === statuses.FAILED).reduce((n, s) => n + s.count, 0),
				warning: 0,
			},
			summary: [...kinds, ...slots.map((s) => `${s.count} ${s.label}`)].join(", "),
			detail: count > 0 && (
				<div>
					{kinds.join(" · ")}
					<Outcomes label="Run outcomes" slots={slots} />
				</div>
			),
		};
	});
}

function MentorWork({ rows, participants }: { rows: WorkspaceRunDay[]; participants: number }) {
	const replies = rows.filter((day) => day.operation === "TURN");
	const drafts = rows.filter((day) => day.operation === "FEEDBACK");
	const responses = replies.filter((day) => day.outcome === "COMPLETED" && day.response != null);
	const people = participants === 1 ? "1 person" : `${participants} people`;
	return (
		<div className="space-y-2">
			{drafts.length > 0 && (
				<div className="flex flex-wrap items-center gap-x-4">
					<span className="inline-flex items-center gap-1.5 font-medium">
						<PenLineIcon aria-hidden className="size-3.5 text-muted-foreground" />
						{countRuns(drafts)} for feedback
					</span>
					<Outcomes label="Preparation outcomes" slots={runSlots(drafts)} />
				</div>
			)}
			{replies.length > 0 && (
				<div className="flex flex-wrap items-center gap-x-4">
					<span className="inline-flex items-center gap-1.5 font-medium">
						<MessageCircleIcon aria-hidden className="size-3.5 text-muted-foreground" />
						{countRuns(replies)} in conversations
					</span>
					<Outcomes label="Turn outcomes" slots={runSlots(replies, true)} />
					<div className="flex w-full flex-wrap gap-x-3 text-xs text-muted-foreground">
						<span>{participants > 0 ? people : "Participant count unavailable"}</span>
						{responses.length > 0 && (
							<span>
								{durationText(
									responses.reduce((n, r) => n + (r.response ?? 0), 0) / countRuns(responses),
								)}{" "}
								average response
							</span>
						)}
					</div>
				</div>
			)}
		</div>
	);
}

function runsFor(activity: MentoringActivity | undefined, mentor: boolean) {
	return (
		activity?.days.filter((day) =>
			mentor
				? day.operation === "FEEDBACK" || day.operation === "TURN"
				: day.operation === "CALIBRATION",
		) ?? []
	);
}

function RunActivity({
	timeline,
	activity,
	previousActivity,
	previousName,
	mentor,
}: Pick<CalendarProps, "activity" | "previousActivity" | "previousName" | "timeline"> & {
	mentor: boolean;
}) {
	const rows = runsFor(activity, mentor);
	if (!activity || rows.length === 0) {
		return null;
	}
	const before = countRuns(runsFor(previousActivity, mentor));
	const total = countRuns(rows);
	return (
		<ActivityRow
			layout={mentor ? "column" : "row"}
			label={mentor ? "Mentoring" : "Calibration tests"}
			icon={mentor ? MessagesSquareIcon : FlaskConicalIcon}
			value={mentor ? `${total} ${total === 1 ? "run" : "runs"}` : String(total)}
			comparison={before > 0 ? { current: total, prior: before, period: previousName } : undefined}
			rows={timeline && runDays(timeline, rows, mentor)}
			timeline={timeline}
		>
			{mentor ? (
				<MentorWork rows={rows} participants={activity.knownParticipants} />
			) : (
				<Outcomes label="Test outcomes" slots={runSlots(rows)} />
			)}
		</ActivityRow>
	);
}

export function WorkspaceReviewCalendar(props: CalendarProps) {
	const { state, previous, previousName, scope, stages, workspaceSlug } = props;
	if (state.status === "loading" || (state.status === "ready" && state.stale)) {
		return (
			<div aria-busy="true" role="status" aria-label="Loading activity">
				<Skeleton className="h-64 w-full" />
			</div>
		);
	}
	const overview = state.status === "ready" ? state.overview : undefined;
	const stage = (key: "reviews" | "results" | "feedback", detail?: ReactNode) => {
		const def = REVIEW_STAGES.find((s) => s.key === key);
		if (!overview || !def || (stages && !stages.includes(key))) {
			return null;
		}
		const total = def.total(overview);
		if (exactCount(total) === 0) {
			return null;
		}
		const before =
			previous.status === "ready" &&
			previous.period.overview.to.getTime() === overview.from.getTime()
				? exactCount(def.total(previous.period.overview))
				: undefined;
		const slots =
			key === "reviews"
				? reviewSlots(overview.reviews, scope).map((s) => ({
						...s,
						label: definitionFor(statuses, s.key).label.toLowerCase(),
					}))
				: def.slots(overview, scope);
		const label = key === "feedback" ? "Feedback by delivery" : `${def.title} by outcome`;
		return (
			<ActivityRow
				layout="column"
				accessory={
					key === "reviews" ? <WorkKinds {...props} counts={overview.workKinds} /> : undefined
				}
				icon={def.icon}
				label={
					{ reviews: "Reviews", feedback: "Feedback delivery", results: "Practice results" }[key]
				}
				value={sumText(total)}
				timeline={overview}
				rows={overview.buckets.map((b) => ({
					start: b.start.getTime(),
					count: def.perBucket(b),
					...dayDetails(b, key, props.provider),
				}))}
				linkFor={(time) => {
					const { from, to } = utcBucketWindow(new Date(time), overview.bucket, overview);
					const search = {
						...scopeSearch(scope),
						from: toUtcDayParam(from),
						to: toUtcDayParam(new Date(to.getTime() - 1)),
						utcDates: true as const,
					};
					return (
						<ReviewListLink workspaceSlug={workspaceSlug} destination={{ list: key, search }} />
					);
				}}
				comparison={
					before !== undefined && before > 0 && total?.missing === 0
						? { current: total.count, prior: before, period: previousName }
						: undefined
				}
				link={
					<ReviewListLink
						workspaceSlug={workspaceSlug}
						destination={{ list: key, search: scopeSearch(scope) }}
					/>
				}
			>
				<Outcomes
					label={label}
					slots={slots}
					workspaceSlug={workspaceSlug}
					hints={
						{
							reviews: { FAILED: reasonHint(overview.failedReviews, true) },
							feedback: {
								WITHHELD: reasonHint(overview.withheldFeedback),
								FAILED: reasonHint(overview.failedFeedback),
							},
							results: undefined,
						}[key]
					}
					places={
						key === "feedback"
							? {
									DELIVERED: <Places {...props} />,
									WITHHELD: <Places {...props} locations={props.withheldLocations} held />,
								}
							: undefined
					}
				/>
				{detail}
			</ActivityRow>
		);
	};
	const reviews = stage("reviews");
	const results =
		overview &&
		stage(
			"results",
			<div className="flex flex-wrap items-center gap-x-3">
				<Practices overview={overview} scope={scope} workspaceSlug={workspaceSlug} />
				{overview.resultsMarkedIncorrect !== null && overview.resultsMarkedIncorrect > 0 && (
					<Outcomes
						slots={[markedIncorrectSlot(overview.resultsMarkedIncorrect, scope)]}
						workspaceSlug={workspaceSlug}
						label="Corrections"
					/>
				)}
			</div>,
		);
	const delivery = stage("feedback");
	const timeline = props.timeline ?? overview;
	const hasMentoring = runsFor(props.activity, true).length > 0;
	const paired = Boolean((reviews ?? results) && (hasMentoring || delivery));
	return (
		<div className="@container">
			<div className={cn("grid gap-x-10 gap-y-6", paired && "@4xl:grid-cols-2")}>
				{(reviews ?? results) && (
					<div
						className={cn(
							"grid min-w-0 content-start gap-y-6",
							paired && "@4xl:row-span-2 @4xl:grid-rows-subgrid",
						)}
					>
						{reviews}
						{results}
					</div>
				)}
				{(hasMentoring || delivery) && (
					<div
						className={cn(
							"grid min-w-0 content-start gap-y-6",
							paired && "@4xl:row-span-2 @4xl:grid-rows-subgrid",
						)}
					>
						{hasMentoring && <RunActivity {...props} timeline={timeline} mentor />}
						{delivery}
					</div>
				)}
			</div>
			<RunActivity {...props} timeline={timeline} mentor={false} />
		</div>
	);
}
