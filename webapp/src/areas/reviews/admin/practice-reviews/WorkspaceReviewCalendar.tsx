import { useState } from "react";
import type { ProviderType } from "@/lib/provider/provider-terms";

import { cn } from "cn";
import type { ReviewBucket, ReviewOverview } from "@/api/types.gen";
import { utcBucketLabel, utcBucketWindow } from "@/components/patterns/metrics/time-buckets";
import { Card, CardHeader, CardTitle } from "@/components/ui/card";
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

import { OVERVIEW_TYPE } from "./overview-type-scale";
import { scopeSearch, type OutcomeScope } from "./review-outcomes";
import { ReviewListLink } from "./ReviewListLink";
import {
	REVIEW_STAGES,
	ReviewStageTile,
	type ReviewPipelineProps,
	type StageDef,
	StageSkeleton,
} from "./ReviewPipeline";

type CalendarProps = Pick<
	ReviewPipelineProps,
	"state" | "previous" | "previousName" | "scope" | "stages"
> & {
	workspaceSlug: string;
	provider?: ProviderType;
	bucket?: number;
	onSelect?: (date: number) => void;
};

export function WorkspaceReviewCalendar({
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
	const feedback = stages?.length === 1 && stages[0] === "feedback";
	const busy = state.status === "loading" || state.stale;
	const shown =
		stages === undefined ? REVIEW_STAGES : REVIEW_STAGES.filter(({ key }) => stages.includes(key));
	const overview = state.status === "ready" ? state.overview : undefined;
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
							<CardTitle>{feedback ? "Feedback history" : "Review calendar"}</CardTitle>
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
								feedback={feedback}
								workspaceSlug={workspaceSlug}
								onSelect={setPicked}
							/>
						)}
					</div>
					{overview && !busy && shown.some(({ key }) => key === "reviews") && (
						<WorkKinds
							counts={overview.workKinds}
							provider={provider}
							scope={scope}
							workspaceSlug={workspaceSlug}
						/>
					)}
				</CardHeader>
				<ul
					aria-busy={busy || undefined}
					aria-label={feedback ? "Feedback by date" : "Review activity by date"}
					className="divide-y"
				>
					{shown.map((stage) => (
						<li key={stage.key} className="space-y-2 py-4 first:pt-0 last:pb-0">
							{overview === undefined ? (
								<StageSkeleton />
							) : (
								<ReviewStageTile
									stage={stage}
									overview={overview}
									previous={previous}
									previousName={previousName}
									stale={busy}
									scope={scope}
									workspaceSlug={busy ? undefined : workspaceSlug}
									calendar
									showAxis={stage === shown.at(-1)}
									comparison={comparison?.map(stage.perBucket)}
									selected={selected?.start.getTime()}
									onSelect={busy ? undefined : setPicked}
								/>
							)}
						</li>
					))}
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
	feedback,
	stages,
	overview,
	selected,
	workspaceSlug,
	onSelect,
}: {
	stages: readonly StageDef[];
	liveOnly?: true;
	feedback: boolean;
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
				<SelectTrigger aria-label={feedback ? "Date in feedback" : "Date in review activity"}>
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
