import { cn } from "cn";
import { FlaskConicalIcon, MessageCircleIcon, PenLineIcon, ArrowRightIcon } from "lucide-react";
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
import { ActivityRow, byDate, type Timeline } from "./ActivityRow";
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
	workspaceSlug: string;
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
						target && (missing ?? 0) === 0 ? (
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

const runKinds = {
	FEEDBACK: { label: "Feedback preparation", icon: PenLineIcon, legend: "Preparation outcomes" },
	TURN: { label: "Mentoring turns", icon: MessageCircleIcon, legend: "Turn outcomes" },
	CALIBRATION: { label: "Calibration tests", icon: FlaskConicalIcon, legend: "Test outcomes" },
};
const countRuns = (days: WorkspaceRunDay[]) => days.reduce((n, day) => n + day.amount, 0);

function RunActivity({
	operation,
	timeline,
	activity,
	previousActivity,
	previousName,
	workspaceSlug,
}: Pick<CalendarProps, "activity" | "previousActivity" | "previousName" | "workspaceSlug"> & {
	operation: keyof typeof runKinds;
	timeline?: Timeline;
}) {
	const rows = activity?.days.filter((day) => day.operation === operation);
	if (!rows || rows.length === 0) {
		return null;
	}
	const before = countRuns(
		previousActivity?.days.filter((day) => day.operation === operation) ?? [],
	);
	const { label, icon, legend } = runKinds[operation];
	const defs = [
		["QUEUED", statuses.QUEUED, "waiting"],
		["LEASED", statuses.RUNNING, "running"],
		["COMPLETED", statuses.COMPLETE, operation === "TURN" ? "answered" : "completed"],
		[
			"HANDED_OFF",
			{ ...statuses.PARTIAL, icon: ArrowRightIcon, badgeVariant: "secondary" },
			"handed off",
		],
		["CANCELLED", statuses.CANCELLED, "cancelled"],
		["FAILED", statuses.FAILED, "failed"],
		["ATTEMPTS_EXHAUSTED", statuses.FAILED, "out of retries"],
		["NOT_STARTED", statuses.FAILED, "expired in queue"],
		["DEADLINE", statuses.FAILED, "timed out"],
		["AUTHORITY_CHANGED", statuses.CANCELLED, "stopped after access changed"],
	] as const;
	const slots = defs.map(([key, def, word]) => ({
		key: key === "LEASED" ? "RUNNING" : key,
		def,
		label: word,
		count: countRuns(rows.filter((day) => (day.outcome ?? day.state) === key)),
	}));
	const responses = rows.filter((day) => day.outcome === "COMPLETED" && day.response != null);
	return (
		<ActivityRow
			label={label}
			icon={icon}
			value={
				operation === "FEEDBACK"
					? `${countRuns(rows)} ${countRuns(rows) === 1 ? "run" : "runs"}`
					: String(countRuns(rows))
			}
			comparison={
				before > 0 ? { current: countRuns(rows), prior: before, period: previousName } : undefined
			}
			rows={timeline && byDate(timeline, rows, countRuns)}
			timeline={timeline}
		>
			<Outcomes label={legend} slots={slots} workspaceSlug={workspaceSlug} />
			<p className="text-xs text-muted-foreground">
				{operation === "TURN" && (
					<>
						Conversations with the Mentor
						{responses.length > 0 && (
							<>
								{" "}
								·{" "}
								{durationText(
									responses.reduce((n, r) => n + (r.response ?? 0), 0) / countRuns(responses),
								)}{" "}
								average response
							</>
						)}
					</>
				)}
				{operation === "FEEDBACK" &&
					"The Mentor can draft several comments or practice cards from one review."}
				{operation === "CALIBRATION" &&
					"Tests on saved work. No live results, feedback or changes to standing."}
			</p>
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
	const run = (operation: keyof typeof runKinds) => (
		<RunActivity {...props} timeline={props.timeline ?? overview} operation={operation} />
	);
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
	return (
		<div className="@container divide-y">
			{stage("reviews")}
			{overview &&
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
				)}
			{run("FEEDBACK")}
			{stage("feedback")}
			{run("TURN")}
			{run("CALIBRATION")}
		</div>
	);
}
