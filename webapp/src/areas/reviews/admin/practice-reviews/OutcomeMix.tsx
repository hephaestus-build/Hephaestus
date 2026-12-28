import type { ReactElement, ReactNode } from "react";

import { cn } from "cn";
import {
	OutcomeLegend,
	OutcomeStrip,
	type OutcomeStripSlot,
} from "@/components/practice-vocabulary/OutcomeStrip";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { formatNumber } from "@/lib/numbers";
import { exactCount, type ShownSum, sumText } from "@/lib/small-counts";

import { OVERVIEW_TYPE } from "./overview-type-scale";
import type { OutcomeSlot } from "./review-outcomes";
import { ReviewListLink } from "./ReviewListLink";

function legendSlot(workspaceSlug: string | undefined, slot: OutcomeSlot): OutcomeStripSlot {
	return {
		...slot,
		link:
			workspaceSlug !== undefined && slot.target !== undefined ? (
				<ReviewListLink workspaceSlug={workspaceSlug} destination={slot.target} />
			) : undefined,
	};
}

export interface OutcomeMixProps {
	/**
	 * Everything the figure counts, which may be more than the legend splits it into; `null` where
	 * the server withholds the whole split, which then has no slot to draw either.
	 */
	total: ShownSum | null;
	slots: readonly OutcomeSlot[];
	/** Open a breakdown at the count. Otherwise the count opens its filtered list. */
	slotAction?: (slot: OutcomeSlot) => ReactElement | undefined;
	caption?: ReactNode;
	/**
	 * Counts that overlap the parts — a met result marked incorrect is still a met
	 * result — listed last in the same row, under their own name, quiet, and
	 * never added to the total. No threshold colours them: they are a correction, not an outcome.
	 */
	flags?: { label: string; slots: readonly OutcomeSlot[] };
	noun: (total: number) => string;
	totalLink?: ReactElement;
	sideBySide?: boolean;
	info?: ReactNode;
	heading?: ReactNode;
	/** The legend's accessible name. */
	label: string;
	/**
	 * The total set against the period before: "4 more than the previous 30 days". `null` while that
	 * period loads, which holds the line so the figure does not move when it lands.
	 */
	delta?: string | null;
	/** Drawn between the total and the legend: the total over time. */
	children?: ReactNode;
	/**
	 * A last item of the legend's row that is no count, such as a rate: "8% failed or timed out".
	 * Drawn after the flags, in the same row.
	 */
	trailing?: ReactNode;
	/** The card's one link, to the list it counts, under the legend. */
	link?: ReactNode;
	/** Given, each count of the legend opens its list filtered to exactly the rows it counts. */
	workspaceSlug?: string;
}

/** The main figure and what it counts, as far as the server shows it. */
function Total({ total, noun, totalLink }: Pick<OutcomeMixProps, "total" | "noun" | "totalLink">) {
	if (total === null || (total.count === 0 && total.missing > 0)) {
		return <p className={OVERVIEW_TYPE.heroNoun}>{sumText(total)}</p>;
	}
	const exact = exactCount(total);
	const figure = (
		<span className="inline-flex flex-wrap items-baseline gap-x-1.5">
			{exact === undefined && <span className={OVERVIEW_TYPE.heroNoun}>At least </span>}
			<span className={cn(OVERVIEW_TYPE.hero, exact === 0 && "text-muted-foreground")}>
				{formatNumber(total.count)}
			</span>{" "}
			<span className={OVERVIEW_TYPE.heroNoun}>{noun(total.count)}</span>
		</span>
	);
	return (
		<p className="flex items-baseline gap-1.5">
			{totalLink !== undefined && exact !== undefined ? (
				<InlineLink render={totalLink} tone="inherit">
					{figure}
				</InlineLink>
			) : (
				figure
			)}
		</p>
	);
}

/** A total, how it changed, then what it splits into. */
export function OutcomeMix({
	total,
	slots,
	slotAction,
	caption,
	flags,
	noun,
	totalLink,
	sideBySide = false,
	info,
	heading,
	label,
	delta,
	children,
	trailing,
	link,
	workspaceSlug,
}: OutcomeMixProps) {
	const shownFlags =
		flags?.slots.filter(({ count, missing }) => count > 0 || (missing ?? 0) > 0) ?? [];
	const legend = slots.map((slot) => {
		const action = slotAction?.(slot);
		return action ? { ...slot, link: action } : legendSlot(workspaceSlug, slot);
	});
	const timeline = (
		<div className={cn(sideBySide ? "@2xl:contents" : "space-y-3")}>
			<div className={cn("space-y-1", sideBySide && "@2xl:pt-4")}>
				{heading != null && <div className="text-sm font-semibold">{heading}</div>}
				<div className="flex items-center gap-1">
					<Total total={total} noun={noun} totalLink={totalLink} />
					{info}
				</div>
				{delta === null && <Skeleton className="h-4 w-40" />}
				{typeof delta === "string" && <p className={OVERVIEW_TYPE.aside}>{delta}</p>}
				{caption}
			</div>
			{children}
		</div>
	);
	const distribution = (
		<div className={sideBySide ? "@2xl:pt-4" : undefined}>
			<OutcomeStrip
				slots={legend}
				label={label}
				afterLegend={
					shownFlags.length === 0 && trailing === undefined ? undefined : (
						<>
							<OutcomeLegend
								slots={shownFlags.map((slot) => legendSlot(workspaceSlug, slot))}
								label={flags?.label ?? ""}
								quiet
								className={sideBySide ? "w-full border-t pt-1" : "contents"}
							/>
							{trailing}
						</>
					)
				}
			/>
		</div>
	);
	return (
		<div
			className={cn(
				"grid gap-3",
				sideBySide &&
					"@2xl:grid-cols-[minmax(0,1.15fr)_minmax(0,2.4fr)_minmax(0,2.45fr)] @2xl:items-start @2xl:gap-4 @4xl:gap-6",
			)}
		>
			{timeline}
			{distribution}
			{link}
		</div>
	);
}
