import { Link } from "@tanstack/react-router";
import { PencilIcon } from "lucide-react";

import { cn } from "cn";
import type { PracticeEditedIn, ReviewPracticeCounts } from "@/api/types.gen";
import {
	practiceSetupLevel,
	practiceSetupLevelFor,
} from "@/areas/practices/admin/practices/practice-search";
import { RESULT_MARK_DEFS } from "@/areas/reviews/vocabulary/result-mark-defs";
import { STALE } from "@/areas/work/activity/activity-tones";
import { InlineLink } from "@/components/common/InlineLink";
import type { PanelState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { detailSearch } from "@/components/layout/detail-drawer/detail-stack";
import { GroupPill } from "@/components/practice-vocabulary/GroupPill";
import { Skeleton } from "@/components/ui/skeleton";
import {
	exactCount,
	REVIEW_FIGURE_WITHHELD,
	shownFigure,
	type ShownSum,
	sumText,
} from "@/lib/small-counts";

import { feedbackComposed, isWithheldRow } from "./practice-totals";
import { familyCount, resultSlots, slotsTotal } from "./review-outcomes";

export interface PracticeResultsSummaryProps {
	workspaceSlug: string;
	practiceSlug: string;
	practiceName: string | undefined;
	/** Where the practice is edited, or `undefined` while unknown: the link then opens its panel. */
	editedIn: PracticeEditedIn | undefined;
	rangeLabel: string;
	counts: PanelState<{ counts?: ReviewPracticeCounts; stale: boolean }>;
}

export function PracticeResultsSummary({
	workspaceSlug,
	practiceSlug,
	practiceName,
	editedIn,
	rangeLabel,
	counts: state,
}: PracticeResultsSummaryProps) {
	const counts = state.status === "ready" ? state.counts : undefined;
	const name = practiceName ?? counts?.practiceName ?? "This practice";
	return (
		<section
			aria-label={`Counts for ${name}`}
			className="flex flex-col gap-3 rounded-lg border p-4 sm:flex-row sm:flex-wrap sm:items-start sm:justify-between"
		>
			<div className="min-w-0 space-y-1">
				<h2 className="flex min-w-0 items-center gap-2 text-base font-semibold break-words">
					{counts?.group && (
						<GroupPill
							size="sm"
							slug={counts.group.slug}
							name={counts.group.name}
							icon={counts.group.icon}
							color={counts.group.color}
							srLabel
						/>
					)}
					{name}
				</h2>
				<p className="text-xs text-muted-foreground">{rangeLabel}</p>
				<p className="text-xs text-muted-foreground">Personal reviews are not counted.</p>
				<p className="text-sm">
					<InlineLink
						className="font-medium"
						render={
							<Link
								to="/w/$workspaceSlug/admin/practices"
								params={{ workspaceSlug }}
								search={detailSearch(
									editedIn === undefined
										? practiceSetupLevel(practiceSlug)
										: practiceSetupLevelFor(practiceSlug, editedIn),
								)}
							/>
						}
					>
						{editedIn === "HEPHAESTUS" ? (
							<>
								<PencilIcon aria-hidden className="mr-1 inline size-3.5" />
								Edit in Practice setup
							</>
						) : (
							"Open in Practice setup"
						)}
					</InlineLink>
				</p>
			</div>
			<Figures state={state} />
		</section>
	);
}

function Figures({ state }: { state: PracticeResultsSummaryProps["counts"] }) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load the counts for this practice"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	// Cached figures from another date range cannot describe this range.
	if (state.status === "loading" || (state.stale && state.counts === undefined)) {
		return (
			<div aria-hidden className="flex gap-6">
				{Array.from({ length: 3 }, (_, index) => (
					<Skeleton key={index} className="h-10 w-24" />
				))}
			</div>
		);
	}
	if (state.counts === undefined) {
		return (
			<p className="max-w-sm text-sm text-muted-foreground">
				No observations to count for this practice in these days.
			</p>
		);
	}
	if (isWithheldRow(state.counts)) {
		return (
			<p className="max-w-sm text-sm text-muted-foreground">
				Figures for this practice are not shown for this range.
			</p>
		);
	}
	const { results, resultsMarkedIncorrect, feedback } = state.counts;
	const slots = results === null ? [] : resultSlots(results);
	const total = results === null ? null : slotsTotal(slots);
	const composed = feedback === null ? null : feedbackComposed(feedback);
	const delivered = feedback === null ? null : familyCount(feedback, "DELIVERED");
	return (
		<dl
			aria-busy={state.stale || undefined}
			className={cn(
				"grid grid-cols-2 gap-x-6 gap-y-2 text-sm sm:flex sm:flex-wrap",
				state.stale && STALE,
			)}
		>
			<Figure label="Observations" value={sumText(total)}>
				{slots
					.filter((slot) => slot.count > 0 || (slot.missing ?? 0) > 0)
					.map((slot) =>
						(slot.missing ?? 0) > 0
							? `${slot.label}: ${REVIEW_FIGURE_WITHHELD}`
							: `${slot.count} ${slot.label}`,
					)
					.join(" · ")}
			</Figure>
			<Figure
				label={RESULT_MARK_DEFS.INCORRECT.label}
				value={outOf(
					resultsMarkedIncorrect === null ? null : shownFigure(resultsMarkedIncorrect),
					total,
				)}
			/>
			<Figure
				label="Feedback delivered"
				value={exactCount(composed) === 0 ? "None" : outOf(delivered, composed)}
			/>
		</dl>
	);
}

/** "3 of 12", and the count alone where either side is withheld in part. */
function outOf(count: ShownSum | null, whole: ShownSum | null): string {
	const of = exactCount(whole);
	return exactCount(count) === undefined || of === undefined
		? sumText(count)
		: `${sumText(count)} of ${of}`;
}

function Figure({ label, value, children }: { label: string; value: string; children?: string }) {
	return (
		<div className="min-w-0">
			<dt className="text-xs text-muted-foreground">{label}</dt>
			<dd className="font-medium tabular-nums">{value}</dd>
			{children !== undefined && children !== "" && (
				<dd className="text-xs text-muted-foreground">{children}</dd>
			)}
		</div>
	);
}
