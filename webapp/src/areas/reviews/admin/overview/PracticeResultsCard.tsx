import { cn } from "cn";
import { ChevronRightIcon, ScanSearchIcon } from "lucide-react";
import type { ReactElement } from "react";

import type { ReviewOverview } from "@/api/types.gen";
import {
	type OutcomeScope,
	resultSlots,
	scopeSearch,
} from "@/areas/reviews/admin/practice-reviews/review-outcomes";
import { ReviewListLink } from "@/areas/reviews/admin/practice-reviews/ReviewListLink";
import { RESULT_MARK_DEFS } from "@/areas/reviews/vocabulary/result-mark-defs";
import { Hatch } from "@/components/patterns/metrics/bar-chart";
import { statusToneClass } from "@/components/patterns/status/status-def";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { FOCUS_RING } from "@/components/ui/focus";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { formatNumber } from "@/lib/numbers";
import { REVIEW_FIGURE_WITHHELD } from "@/lib/small-counts";

import type { PracticeResultsRow } from "./practice-results";

const Incorrect = RESULT_MARK_DEFS.INCORRECT.icon;

/** The columns of the rows and of the line that names them. A narrow card puts the name above. */
const COLUMNS =
	"grid grid-cols-[minmax(0,1fr)_4.75rem_1rem] items-center gap-x-3 @2xl:grid-cols-[minmax(0,1.2fr)_minmax(0,1fr)_4.75rem_1rem]";

export interface PracticeResultsCardProps {
	workspaceSlug: string;
	/** Opens the results day by day. */
	link: ReactElement;
	results: ReviewOverview["results"];
	/** Absent while the practices load. */
	rows?: readonly PracticeResultsRow[];
	scope: OutcomeScope;
	/** "Last 30 days" */
	periodName: string;
	/** "Previous 30 days". Absent when there is no earlier period. */
	previousName?: string;
}

/**
 * How often the work met each practice. Every practice stands in the workspace's order and all bars
 * share one scale of counts, so three of three never looks like three hundred of three hundred.
 */
export function PracticeResultsCard({
	workspaceSlug,
	link,
	results,
	rows,
	scope,
	periodName,
	previousName,
}: PracticeResultsCardProps) {
	const most = Math.max(
		1,
		...(rows ?? []).flatMap(({ now, before }) => [now?.decided ?? 0, before?.decided ?? 0]),
	);
	return (
		<Card size="sm">
			<CardHeader>
				<CardTitle
					render={
						<h3 className="flex items-center gap-2">
							<ScanSearchIcon aria-hidden className="size-4 shrink-0 text-muted-foreground" />
							<InlineLink render={link}>Results by practice</InlineLink>
						</h3>
					}
				/>
			</CardHeader>
			<CardContent className="@container grid gap-3">
				{results === null ? (
					<p className="text-muted-foreground">Results: {REVIEW_FIGURE_WITHHELD.toLowerCase()}</p>
				) : (
					<ul
						aria-label="Results by outcome"
						className="grid grid-cols-2 gap-x-4 gap-y-3 tabular-nums @2xl:grid-cols-4"
					>
						{resultSlots(results, scope).map(({ key, def, count, missing = 0, target }) => (
							<li key={key} className="min-w-0">
								<span className="flex items-center gap-1.5 text-xs text-muted-foreground">
									<def.icon
										aria-hidden
										className={cn("size-3.5 shrink-0", statusToneClass(def.badgeVariant))}
									/>
									{def.label}
								</span>
								<span
									className={cn(
										"text-2xl font-semibold tracking-tight",
										count === 0 && "text-muted-foreground",
									)}
								>
									{target && missing === 0 && count > 0 ? (
										<InlineLink
											render={<ReviewListLink workspaceSlug={workspaceSlug} destination={target} />}
										>
											{formatNumber(count)}
											<span className="sr-only"> {def.label.toLowerCase()}</span>
										</InlineLink>
									) : (
										(missing > 0 && REVIEW_FIGURE_WITHHELD) || formatNumber(count)
									)}
								</span>
							</li>
						))}
					</ul>
				)}
				<div className="border-t pt-2 tabular-nums">
					<div className={cn(COLUMNS, "px-2 pb-1 text-xs text-muted-foreground")}>
						<span className="@max-2xl:hidden">Practice</span>
						<span className="flex items-center gap-1.5">
							<span aria-hidden className="relative h-2.5 w-3 overflow-hidden bg-warning">
								<span className="text-background">
									<Hatch />
								</span>
							</span>
							Not met, {periodName.toLowerCase()}
						</span>
						<span className="text-end">{previousName}</span>
					</div>
					{rows === undefined ? (
						<Skeleton className="h-80 w-full" role="status" aria-label="Loading practices…" />
					) : (
						<ul aria-label="Practices" className="divide-y">
							{rows.map((row) => (
								<li key={row.slug} className="flex">
									<ReviewListLink
										workspaceSlug={workspaceSlug}
										destination={{
											list: "results",
											search: { ...scopeSearch(scope), practiceSlug: [row.slug] },
										}}
										className={cn(
											COLUMNS,
											"group min-h-10 w-full rounded-md px-2 py-1.5 hover:bg-muted/60",
											rows.length <= 10 && "@lg:@max-2xl:gap-y-2 @lg:@max-2xl:py-3",
											FOCUS_RING,
										)}
									>
										<span className="flex min-w-0 flex-wrap items-baseline gap-x-2 @max-2xl:col-span-full">
											<span className="font-medium wrap-anywhere group-hover:underline">
												{row.name}
											</span>
											{row.markedIncorrect > 0 && (
												<span
													className={cn(
														"inline-flex items-center gap-1 text-xs whitespace-nowrap",
														row.suspect ? "font-medium text-destructive" : "text-muted-foreground",
													)}
												>
													<Incorrect aria-hidden className="size-3" />
													{formatNumber(row.markedIncorrect)} marked incorrect
												</span>
											)}
										</span>
										<PracticeBar row={row} most={most} />
										<span className="text-end text-xs text-muted-foreground">
											{row.before !== undefined && (
												<>
													<span className="sr-only">, before: </span>
													{countText(row.before)}
												</>
											)}
										</span>
										<ChevronRightIcon
											aria-hidden
											className="size-4 text-muted-foreground group-hover:text-foreground"
										/>
									</ReviewListLink>
								</li>
							))}
						</ul>
					)}
				</div>
			</CardContent>
		</Card>
	);
}

function countText(counts: PracticeResultsRow["now"]) {
	if (counts === null) {
		return REVIEW_FIGURE_WITHHELD;
	}
	return counts.decided === 0
		? "—"
		: `${formatNumber(counts.notMet)} of ${formatNumber(counts.decided)}`;
}

function PracticeBar({
	row: { now, before, undecided },
	most,
}: {
	row: PracticeResultsRow;
	most: number;
}) {
	if (now === null || now.decided === 0) {
		let reason = "No results";
		if (now === null) {
			reason = REVIEW_FIGURE_WITHHELD;
		} else if (undecided > 0) {
			reason = "None met or not met";
		}
		return <span className="text-xs text-muted-foreground">{reason}</span>;
	}
	const width = (count: number) => `${(100 * count) / most}%`;
	return (
		<span className="flex items-center gap-3">
			<span className="w-20 shrink-0 whitespace-nowrap">
				<span className="font-semibold">{formatNumber(now.notMet)}</span>
				<span className="text-muted-foreground"> of {formatNumber(now.decided)}</span>
				<span className="sr-only"> not met</span>
			</span>
			<span aria-hidden className="grid min-w-0 flex-1 gap-0.5">
				<span
					className="flex h-2.5 w-(--decided) min-w-1 overflow-hidden rounded-xs bg-muted-foreground/20"
					style={{ "--decided": width(now.decided) }}
				>
					<span
						className="relative h-full w-(--not-met) bg-warning"
						style={{ "--not-met": `${(100 * now.notMet) / now.decided}%` }}
					>
						<span className="text-background">
							<Hatch />
						</span>
					</span>
				</span>
				{before && before.decided > 0 && (
					<span
						className="flex h-1 w-(--decided) min-w-1 overflow-hidden rounded-xs bg-muted-foreground/15"
						style={{ "--decided": width(before.decided) }}
					>
						<span
							className="h-full w-(--not-met) bg-muted-foreground/60"
							style={{ "--not-met": `${(100 * before.notMet) / before.decided}%` }}
						/>
					</span>
				)}
			</span>
		</span>
	);
}
