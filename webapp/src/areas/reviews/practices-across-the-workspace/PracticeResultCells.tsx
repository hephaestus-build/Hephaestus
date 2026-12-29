import type { PracticeWeek } from "@/api/types.gen";
import {
	scopeOf,
	type PracticeReviewPeriod,
} from "@/areas/reviews/admin/practice-reviews/PracticeReviewPeriods";
import { resultSlots } from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import { UTC_DAY_MS } from "@/areas/reviews/admin/practice-reviews/review-range";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import { statusToneClass } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { OutcomeStrip } from "@/components/practice-vocabulary/OutcomeStrip";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Popover,
	PopoverTrigger,
	PopoverContent,
	PopoverTitle,
	PopoverClose,
} from "@/components/ui/popover";
import { TableCell, TableHead } from "@/components/ui/table";
import { formatUtcShortDay } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";

export interface PracticeResults {
	workspaceSlug: string;
	practiceSlug: string;
	period: PracticeReviewPeriod;
	weeks?: PracticeWeek[];
	label: string;
}

export function PracticeResultHead({ label }: { label: string }) {
	return (
		<>
			<TableHead scope="col" className="min-w-24">
				Results
				<br />
				{label}
			</TableHead>
			{(["MET", "NOT_MET", "DOES_NOT_APPLY", "COULD_NOT_DETERMINE"] as const).map((key) => {
				const { icon: Icon, label: name, badgeVariant } = OUTCOME_DEFS[key];
				return (
					<TableHead scope="col" key={key} numeric className="whitespace-normal">
						<span className="inline-flex items-center gap-1">
							<Icon aria-hidden className={statusToneClass(badgeVariant)} />
							{name}
						</span>
					</TableHead>
				);
			})}
			<TableHead scope="col">Met by week</TableHead>
		</>
	);
}

const WEEK = 7 * UTC_DAY_MS;
function monday(time: Date) {
	return time.getTime() - ((time.getUTCDay() + 6) % 7) * UTC_DAY_MS;
}

// Keep sparse weeks in place. Joining across a week without enough decisions would imply a trend.
function WeeklyShare({
	weeks,
	period,
	workspaceSlug,
	practiceSlug,
}: Omit<PracticeResults, "label"> & { weeks: PracticeWeek[] }) {
	const first = monday(period.from);
	const width = 96;
	const span = Math.max(1, Math.ceil((period.to.getTime() - first) / WEEK) - 1);
	const dots = weeks.flatMap((week) => {
		const { start, met, notMet } = week;
		const decided = met + notMet;
		if (decided < 5) {
			return [];
		}
		const share = met / decided;
		const day = new Date(Math.max(first, period.from.getTime(), start.getTime()));
		return [
			{
				start: start.getTime(),
				x: 2 + ((width - 4) * (start.getTime() - first)) / WEEK / span,
				y: 2 + 24 * (1 - share),
				label: formatUtcShortDay(day),
				percent: Math.round(share * 100),
				slots: resultSlots(
					week,
					scopeOf(
						{
							...period,
							from: day,
							to: new Date(Math.min(period.to.getTime(), start.getTime() + WEEK)),
						},
						practiceSlug,
					),
				).slice(0, 2),
			},
		];
	});
	if (dots.length === 0) {
		return null;
	}
	return (
		<Popover>
			<PopoverTrigger
				render={<Button variant="ghost" size="sm" />}
				aria-label={`Weekly results for ${period.reviews?.practiceName ?? practiceSlug}`}
			>
				<span className="h-7 w-24">
					<svg viewBox="0 0 96 28" aria-hidden className="size-full text-success">
						<path
							d="M0 14H96"
							stroke="currentColor"
							className="text-border"
							strokeDasharray="2 2"
						/>
						{dots.map(({ start, x, y }, i) => {
							const previous = dots[i - 1];
							return (
								<g key={start}>
									{previous && start - previous.start === WEEK && (
										<line
											x1={previous.x}
											x2={x}
											y1={previous.y}
											y2={y}
											stroke="currentColor"
											strokeWidth={1.5}
										/>
									)}
									<circle cx={x} cy={y} r={2} fill="currentColor" />
								</g>
							);
						})}
					</svg>
				</span>
			</PopoverTrigger>
			<PopoverContent>
				<PopoverTitle>Met among decided results</PopoverTitle>
				<div className="grid max-h-64 grid-cols-[auto_auto_1fr_1fr] items-baseline gap-2 overflow-auto text-sm tabular-nums">
					<span>Week of</span>
					<span>Share</span>
					<span>Met</span>
					<span>Not met</span>
					{dots.map(({ label, start, percent, slots }) => (
						<div key={start} className="col-span-full grid grid-cols-subgrid">
							<span>{label}</span>
							<span>{percent}%</span>
							{slots.map(({ target, key, count, label: name }) =>
								target && count > 0 ? (
									<InlineLink
										key={key}
										tone="count"
										aria-label={`${label}, ${count} ${name}`}
										render={<ReviewListLink workspaceSlug={workspaceSlug} destination={target} />}
									>
										{formatNumber(count)}
									</InlineLink>
								) : (
									<span key={key}>{count}</span>
								),
							)}
						</div>
					))}
				</div>
				<PopoverClose render={<Button variant="outline" size="sm" />}>Close</PopoverClose>
			</PopoverContent>
		</Popover>
	);
}

export function PracticeResultCells({
	workspaceSlug,
	practiceSlug,
	period,
	weeks,
	label,
}: PracticeResults) {
	const counts = period.reviews?.results;
	const empty = label === "All time" ? "No results" : `No results in ${label}`;
	const slots = counts ? resultSlots(counts, scopeOf(period, practiceSlug)) : [];
	if (counts === null || !slots.some((slot) => slot.count > 0 || (slot.missing ?? 0) > 0)) {
		return (
			<TableCell colSpan={6} className="text-xs text-muted-foreground">
				{counts === null ? "Results hidden" : empty}
			</TableCell>
		);
	}
	return (
		<>
			<TableCell>
				<OutcomeStrip label="Results" slots={slots} legendClassName="sr-only" />
			</TableCell>
			{slots.map(({ key, count, missing, target, label: name }) => (
				<TableCell key={key} numeric>
					{count > 0 && target ? (
						<InlineLink
							tone="count"
							aria-label={`${count} ${name}`}
							render={<ReviewListLink workspaceSlug={workspaceSlug} destination={target} />}
						>
							{formatNumber(count)}
						</InlineLink>
					) : (
						<span className="text-muted-foreground">{(missing ?? 0) > 0 ? "—" : count}</span>
					)}
				</TableCell>
			))}
			<TableCell>
				{weeks && (
					<WeeklyShare
						workspaceSlug={workspaceSlug}
						practiceSlug={practiceSlug}
						weeks={weeks}
						period={period}
					/>
				)}
			</TableCell>
		</>
	);
}
