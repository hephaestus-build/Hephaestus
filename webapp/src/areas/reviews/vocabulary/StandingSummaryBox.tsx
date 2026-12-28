import type { ReactNode, ReactElement } from "react";

import { cn } from "cn";
import type { PracticeStanding } from "@/api/types.gen";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";

import { PRACTICE_STANDING_DEFS } from "./practice-group-standing-defs";
import { PracticeGroupStandingRing } from "./PracticeGroupStandingRing";
import { type StandingCounts, countPracticeStandings, STANDING_SEGMENTS } from "./standing-counts";
import { StandingCountsList, type StandingCountsListProps } from "./StandingCountsList";

/**
 * Where the box sits. `fit` is as wide as it needs beside a title, the legend wraps to fit; `fill`
 * is a card across the page, the legend on one line that wraps and `children` at its end, under
 * the legend below `sm`.
 */
type StandingSummaryLayout = "fit" | "fill";

const LAYOUTS: Record<StandingSummaryLayout, { box: string; text: string; legend: string }> = {
	fit: {
		box: "inline-flex max-w-full gap-4",
		text: "flex-1",
		legend: "flex flex-row flex-wrap gap-x-4 gap-y-1.5",
	},
	fill: {
		box: "flex w-full flex-wrap gap-x-6 gap-y-3",
		text: "flex-1 basis-40",
		legend: "flex flex-row flex-wrap gap-x-4 gap-y-1",
	},
};

/**
 * The summary beside a level's title and the split on Workspace practices share this frame.
 */
export const SUMMARY_FRAME = "rounded-xl border bg-background p-4";

export interface StandingSummaryBoxProps {
	/** "12 practices in 4 groups", "5 practices in this group". */
	label: string;
	/**
	 * How many practices sit at each standing: the ring draws them, and the legend lists the ones
	 * present in the ring's own order.
	 */
	counts: StandingCounts;
	filter?: StandingCountsListProps["filter"];
	loading?: boolean;
	layout?: StandingSummaryLayout;
	/** Where the summary leads, after the legend; it stands while the counts load. */
	children?: ReactNode;
	/** An (i) after the label that says what the ring and its counts mean. */
	info?: ReactNode;
	className?: string;
}

/**
 * The hairline box that sums up a set of practices: a ring, the count of practices it stands
 * for, and one line per standing present with its count. A practice group's level wears it
 * beside its title; the page header lays it across the page with its destination at the end.
 */
export function StandingSummaryBox({
	label,
	counts,
	filter,
	loading = false,
	layout = "fit",
	children,
	info,
	className,
}: StandingSummaryBoxProps) {
	const { box, text, legend } = LAYOUTS[layout];
	return (
		<div className={cn("items-center", SUMMARY_FRAME, box, className)}>
			{loading ? (
				<Skeleton className="size-15 shrink-0 rounded-full" />
			) : (
				<PracticeGroupStandingRing counts={counts} />
			)}
			<div className={cn("flex min-w-0 flex-col gap-1.5", text)}>
				{loading ? (
					<Skeleton className="h-4 w-36" />
				) : (
					<span className="text-xs font-semibold text-muted-foreground">
						{label}
						{info !== undefined && <> {info}</>}
					</span>
				)}
				{loading ? (
					<div className={legend}>
						<Skeleton className="h-5 w-24" />
						<Skeleton className="h-5 w-28" />
						<Skeleton className="h-5 w-28" />
					</div>
				) : (
					<StandingCountsList
						counts={counts}
						filter={filter}
						aria-label="Practices by standing"
						className={cn("items-center", legend)}
					/>
				)}
			</div>
			{children}
		</div>
	);
}

type HomeStanding = Pick<PracticeStanding, "name" | "slug" | "standing">;

export function HomeStandings({
	rows,
	footer,
	label,
	all,
	link,
}: {
	rows: readonly HomeStanding[];
	footer?: ReactNode;
	label: string;
	all: ReactNode;
	link: (slug: string) => ReactElement;
}) {
	const visible = STANDING_SEGMENTS.flatMap(({ standing }) =>
		rows.filter((row) => row.standing === standing),
	).slice(0, 5);
	return (
		<StandingSummaryBox layout="fill" counts={countPracticeStandings(rows)} label={label}>
			{all}
			<ul aria-label="Practices on Home" className="w-full divide-y border-t">
				{visible.map((row) => (
					<li
						key={row.slug}
						className="flex flex-wrap items-center justify-between gap-2 py-2 last:pb-0"
					>
						<InlineLink render={link(row.slug)} size="sm">
							{row.name}
						</InlineLink>
						<StatusBadge wrap def={definitionFor(PRACTICE_STANDING_DEFS, row.standing)} />
					</li>
				))}
			</ul>
			{footer}
		</StandingSummaryBox>
	);
}
