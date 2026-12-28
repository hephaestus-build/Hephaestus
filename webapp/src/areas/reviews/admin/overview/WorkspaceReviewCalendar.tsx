import { cn } from "cn";
import {
	MessagesSquareIcon,
	FlaskConicalIcon,
	MessageCircleIcon,
	WorkflowIcon,
	UsersIcon,
} from "lucide-react";
import type { ReactNode } from "react";
import type { MentoringActivity, ReviewBucket, WorkspaceRunDay } from "@/api/types.gen";
import {
	markedIncorrectSlot,
	reviewSlots,
	scopeSearch,
	type OutcomeSlot,
} from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import {
	REVIEW_STAGES,
	type ReviewPipelineProps,
} from "@/areas/reviews/admin/practice-reviews/ReviewPipeline";
import { FEEDBACK_LOCATION_DEFS } from "@/areas/reviews/vocabulary/feedback-location-defs";
import { WITHHOLDING_REASON_DEFS } from "@/areas/reviews/vocabulary/withholding-defs";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { utcBucketWindow } from "@/components/patterns/metrics/time-buckets";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, statusToneClass } from "@/components/patterns/status/status-def";
import {
	OWN_REVIEW_STATUS_DEFS as statuses,
	reviewStopReasonSentence,
} from "@/components/practice-vocabulary/review-status-defs";
import { InlineLink } from "@/components/ui/inline-link";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";

import { Skeleton } from "@/components/ui/skeleton";
import { Spinner } from "@/components/ui/spinner";
import { toUtcDayParam } from "@/lib/date-range-search";

import { ActivityRow } from "@/components/patterns/metrics/ActivityRow";
import { isKnownItemKind, itemKindNoun, itemKindIcon } from "@/lib/item-kinds";
import { exactCount, sumText } from "@/lib/small-counts";
import { alignReviewDates, type Timeline } from "./review-timeline";
import { runSlots } from "./run-outcomes";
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

function outcomeTone({ key, def }: Pick<OutcomeSlot, "key" | "def">) {
	if (key === "RUNNING" || key === "COULD_NOT_DETERMINE") {
		return "default";
	}
	return def.badgeVariant;
}
function segments(slots: OutcomeSlot[]) {
	return slots
		.filter((slot) => slot.count > 0)
		.map(({ key, count, def }) => ({ key, count, tone: outcomeTone({ key, def }) }));
}
function dayDetails(
	bucket: ReviewBucket,
	key: "reviews" | "results" | "feedback",
	provider: CalendarProps["provider"],
	slots: OutcomeSlot[],
) {
	const counts = bucket.breakdown?.[key];
	if (!counts) {
		return {};
	}
	const outcomes = slots
		.map((slot) => {
			const code = slot.key === "notMet" ? "NOT_MET" : slot.key.toUpperCase();
			const count = (counts[code] ?? 0) + (code === "WITHHELD" ? (counts.REJECTED ?? 0) : 0);
			return { ...slot, count, Icon: code === "RUNNING" ? Spinner : slot.def.icon };
		})
		.filter((slot) => slot.count > 0);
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
		segments: segments(outcomes),
		summary: [
			...outcomes.map((row) => `${row.count} ${row.label}`),
			...work.map((row) => row.label),
		].join(", "),
		detail: (
			<div className="space-y-1">
				<div className="flex flex-wrap gap-x-3 gap-y-1">
					{outcomes.map(({ key: state, count, label, def, Icon }) => (
						<span key={state} className="inline-flex items-center gap-1">
							<Icon
								aria-hidden
								className={cn("size-3.5", statusToneClass(outcomeTone({ key: state, def })))}
							/>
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
		<ul aria-label={label} className={places ? "grid divide-y" : "flex flex-wrap gap-x-4 gap-y-1"}>
			{slots
				.filter((slot) => slot.count > 0 || (slot.missing ?? 0) > 0)
				.map(({ key, def, label: word, count, missing, target }) => {
					const Icon = key === "RUNNING" ? Spinner : def.icon;
					const body = (
						<>
							<Icon
								aria-hidden
								className={cn("size-3.5 shrink-0", statusToneClass(outcomeTone({ key, def })))}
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
									? "grid min-h-6 items-center gap-x-2 gap-y-1 py-1.5 first:pt-0 last:pb-0 @sm:grid-cols-[8rem_1fr]"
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
		PRACTICE_PAGES: "in Hephaestus",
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
				const destination = labels[location];
				return (
					<li key={location}>
						<InlineLink
							tone="action"
							aria-label={`${n} ${destination} ${where.toLowerCase()}`}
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
							{location === "PRACTICE_PAGES" ? (
								<HephaestusMark size={16} />
							) : (
								<Icon aria-hidden className="size-3.5" />
							)}
							{n} {destination}
						</InlineLink>
					</li>
				);
			})}
		</ul>
	);
}

const countRuns = (days: { amount: number }[]) => days.reduce((n, day) => n + day.amount, 0);
function runDays(timeline: Timeline, rows: WorkspaceRunDay[]) {
	return timeline.buckets.map(({ start }) => {
		const { from, to } = utcBucketWindow(start, timeline.bucket, timeline);
		const runs = rows.filter(({ day }) => day >= from && day < to);
		const slots = runSlots(runs).filter((s) => s.count > 0);
		const count = countRuns(runs);
		const kinds = triggers(runs).map(({ label }) => label);
		return {
			start: start.getTime(),
			count,
			segments: segments(slots),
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

function triggers(rows: WorkspaceRunDay[]) {
	const reviews = countRuns(rows.filter((row) => row.operation === "FEEDBACK"));
	const messages = countRuns(rows.filter((row) => row.operation === "TURN"));
	return [
		{
			Icon: WorkflowIcon,
			amount: reviews,
			label: reviews === 1 ? "1 after a review" : `${reviews} after reviews`,
		},
		{
			Icon: MessageCircleIcon,
			amount: messages,
			label: messages === 1 ? "1 from a message" : `${messages} from messages`,
		},
	].filter((trigger) => trigger.amount > 0);
}

function MentorWork({ rows, participants }: { rows: WorkspaceRunDay[]; participants: number }) {
	return (
		<>
			<Outcomes label="Mentoring outcomes" slots={runSlots(rows)} />
			<div className="flex flex-wrap gap-x-4 gap-y-1 text-xs text-muted-foreground">
				{triggers(rows).map(({ Icon, label }) => (
					<span key={label} className="inline-flex items-center gap-1.5">
						<Icon aria-hidden className="size-3.5" />
						{label}
					</span>
				))}
				{participants > 0 && (
					<span className="inline-flex items-center gap-1.5">
						<UsersIcon aria-hidden className="size-3.5" />
						{participants} {participants === 1 ? "person" : "people"}
					</span>
				)}
			</div>
		</>
	);
}

function mentorRuns(activity?: MentoringActivity) {
	return (
		activity?.days.filter((day) => day.operation === "FEEDBACK" || day.operation === "TURN") ?? []
	);
}

function testSeries(timeline: Timeline, days: MentoringActivity["testDays"]) {
	return timeline.buckets.map(({ start }) => {
		const { from, to } = utcBucketWindow(start, timeline.bucket, timeline);
		const rows = days.filter(({ day }) => day >= from && day < to);
		const sum = (field: "queued" | "running" | "complete" | "partial" | "failed" | "cancelled") =>
			rows.reduce((n, r) => n + r[field], 0);
		const slots = reviewSlots({
			queued: sum("queued"),
			running: sum("running"),
			complete: sum("complete"),
			partial: sum("partial"),
			failed: sum("failed"),
			cancelled: sum("cancelled"),
		})
			.filter((s) => s.count > 0)
			.map((slot) => ({ ...slot, label: definitionFor(statuses, slot.key).label.toLowerCase() }));
		return {
			start: start.getTime(),
			count: countRuns(rows),
			segments: segments(slots),
			summary: slots.map((s) => `${s.count} ${s.label}`).join(", "),
			detail: slots.length > 0 && <Outcomes label="Test outcomes" slots={slots} />,
		};
	});
}
function PracticeTests({ summary: p }: { summary: NonNullable<MentoringActivity["calibration"]> }) {
	const slots = reviewSlots(p).map((slot) => ({
		...slot,
		label: definitionFor(statuses, slot.key).label.toLowerCase(),
	}));
	return (
		<>
			<Outcomes label="Test outcomes" slots={slots} />
			<div className="flex flex-wrap gap-x-3 gap-y-1 text-xs text-muted-foreground">
				{p.practices > 0 && (
					<span>
						{p.practices} {p.practices === 1 ? "practice" : "practices"}
					</span>
				)}
				{p.versions > 0 && (
					<span>
						{p.versions} {p.versions === 1 ? "version tested" : "versions tested"}
					</span>
				)}
				{p.savedCases > 0 && (
					<span>
						{p.savedCases} {p.savedCases === 1 ? "saved case" : "saved cases"}
					</span>
				)}
				{p.comparisons > 0 && (
					<span>
						{p.comparisons} {p.comparisons === 1 ? "version comparison" : "version comparisons"}
					</span>
				)}
			</div>
		</>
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
	const overview =
		state.status === "ready" ? alignReviewDates(state.overview, props.timeline) : undefined;
	const timeline = props.timeline ?? overview;
	const runs = mentorRuns(props.activity);
	const beforeRuns = countRuns(mentorRuns(props.previousActivity));
	const mentorSeries = timeline && runs.length > 0 ? runDays(timeline, runs) : [];
	const tests = props.activity?.testDays ?? [];
	const totalTests = countRuns(tests);
	const testRows = timeline && totalTests > 0 ? testSeries(timeline, tests) : [];
	const scaleMax = Math.max(
		...testRows.map((row) => row.count),
		0,
		...mentorSeries.map((row) => row.count),
		...(overview?.buckets.map((b) =>
			Math.max(
				b.reviews ?? 0,
				b.results ?? 0,
				stages?.includes("feedback") === false ? 0 : (b.feedback ?? 0),
			),
		) ?? []),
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
				scaleMax={scaleMax}
				accessory={
					key === "reviews" ? <WorkKinds {...props} counts={overview.workKinds} /> : undefined
				}
				icon={def.icon}
				label={{ reviews: "Reviews", feedback: "Review feedback", results: "Results" }[key]}
				value={sumText(total)}
				timeline={overview}
				rows={overview.buckets.map((b) => ({
					start: b.start.getTime(),
					count: def.perBucket(b),
					...dayDetails(b, key, props.provider, slots),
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
			<div className="flex flex-wrap items-center gap-x-3 gap-y-1">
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
	const totalRuns = countRuns(runs);
	return (
		<div className="@container divide-y">
			<div className="empty:hidden">
				{reviews}
				{results}
			</div>
			<div className="empty:hidden">
				{props.activity && totalRuns > 0 && (
					<ActivityRow
						label="Mentoring"
						icon={MessagesSquareIcon}
						value={`${totalRuns} ${totalRuns === 1 ? "run" : "runs"}`}
						comparison={
							beforeRuns > 0
								? { current: totalRuns, prior: beforeRuns, period: previousName }
								: undefined
						}
						rows={mentorSeries}
						timeline={timeline}
						scaleMax={scaleMax}
					>
						<MentorWork rows={runs} participants={props.activity.knownParticipants} />
					</ActivityRow>
				)}
				{delivery}
			</div>
			{props.activity?.calibration && totalTests > 0 && (
				<ActivityRow
					icon={FlaskConicalIcon}
					label="Calibration"
					value={totalTests + (totalTests === 1 ? " test" : " tests")}
					timeline={timeline}
					rows={testRows}
					scaleMax={scaleMax}
				>
					<PracticeTests summary={props.activity.calibration} />
				</ActivityRow>
			)}
		</div>
	);
}
