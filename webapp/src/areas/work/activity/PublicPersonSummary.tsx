import { cn } from "cn";
import { useActivityGrammar } from "./activity-grammar";

import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { BucketBars } from "@/components/patterns/metrics/BucketBars";
import { STAT_TILE_GRID, StatTile } from "@/components/patterns/metrics/StatTile";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { FOCUS_RING } from "@/components/ui/focus";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { formatCalendarDate } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import { activityCategory, CODE_CHANGES, type ActivityCategoryDef } from "./activity-kind-defs";
import { contributionsNote, type PeopleRow } from "./activity-people-rows";
import { type ActivityCategory, categoryLevel } from "./activity-search";
import { contributionWeekRows } from "./activity-tally";
import { ACTIVITY_TONES } from "./activity-tones";
import { publicActivitySpanLabel } from "./public-person-activity";

/** A published total as a tile: the registry's glyph where one means the same thing, else none. */
interface Total {
	title: string;
	value: number;
	qualifier: string;
	secondary?: { count: number; label: string };
	category: ActivityCategory;
	mark?: Pick<ActivityCategoryDef, "icon" | "tone">;
}

/** The seven published totals and exact weekly contribution values, with work-kind drilldowns. */
export function PublicPersonSummary({
	row,
	stale,
	span,
}: {
	row: Pick<PeopleRow, "counts" | "weeks">;
	stale: boolean;
	span: { from: Date; to: Date };
}) {
	const grammar = useActivityGrammar();
	const change = grammar.adapter?.change ?? CODE_CHANGES;
	const { counts } = row;
	const spanLabel = publicActivitySpanLabel(span.from, span.to);
	const others: Total[] = [
		{
			title: activityCategory("pull-requests", grammar).label,
			category: "pull-requests",
			value: counts.pullRequestsMerged,
			qualifier: "merged",
			secondary: { count: counts.pullRequestsOpened, label: "opened" },
			mark: activityCategory("pull-requests", grammar),
		},
		{
			title: "Reviews",
			category: "reviews",
			value: counts.pullRequestsReviewed,
			qualifier: `distinct ${change.many}`,
			secondary: {
				count: counts.peopleHelped,
				label: `${counts.peopleHelped === 1 ? "person" : "people"} helped`,
			},
			mark: activityCategory("reviews", grammar),
		},
		{
			title: "Issues",
			category: "issues",
			value: counts.issuesOpened,
			qualifier: "opened",
			mark: activityCategory("issues", grammar),
		},
	];
	return (
		<>
			{stale && (
				<p className="text-sm text-muted-foreground">
					{spanLabel === undefined
						? "These figures are updating."
						: `These figures are for ${spanLabel} while activity updates.`}
				</p>
			)}
			<div className="@container">
				<ul aria-label="Published totals" className={STAT_TILE_GRID}>
					<li className="flex">
						<StatTile
							variant={counts.contributions > 0 || counts.activeWeeks > 0 ? undefined : "muted"}
							icon={null}
							title="Contributions"
							value={formatNumber(counts.contributions)}
							detail={
								<p className="text-xs text-muted-foreground">
									{formatNumber(counts.activeWeeks)} active{" "}
									{counts.activeWeeks === 1 ? "week" : "weeks"}
								</p>
							}
						>
							{counts.contributions > 0 && (
								<BucketBars
									rows={contributionWeekRows(row.weeks, span)}
									bucket="WEEK"
									span={span}
									name="Contributions"
									fill="var(--color-chart-3)"
								/>
							)}
						</StatTile>
					</li>
					{others.map((total) => (
						<li key={total.title} className="flex">
							<TotalTile total={total} />
						</li>
					))}
				</ul>
				<p className="text-xs text-muted-foreground">
					{contributionsNote(grammar.adapter?.change)}
				</p>
			</div>
			<Collapsible>
				<CollapsibleSummary>Show weekly contributions</CollapsibleSummary>
				<CollapsibleContent className="pt-3">
					{row.weeks.length === 0 ? (
						<p className="text-sm text-muted-foreground">No weekly activity in this range.</p>
					) : (
						<Table aria-label="Contributions by week">
							<TableHeader>
								<TableRow variant="static">
									<TableHead>Week of (UTC)</TableHead>
									<TableHead numeric>Contributions</TableHead>
								</TableRow>
							</TableHeader>
							<TableBody>
								{row.weeks.map((week) => (
									<TableRow key={week.start.getTime()} variant="static">
										<TableCell>{formatCalendarDate(week.start)}</TableCell>
										<TableCell numeric>{formatNumber(week.contributions)}</TableCell>
									</TableRow>
								))}
							</TableBody>
						</Table>
					)}
					<p className="text-xs text-muted-foreground">
						Only active weeks appear. If you review the same {change.one} in several weeks, it
						counts once per week and once in the total.
					</p>
				</CollapsibleContent>
			</Collapsible>
		</>
	);
}

/** One total's tile, muted at zero as a member's tile with nothing behind it is. */
function TotalTile({ total }: { total: Total }) {
	const { title, value, qualifier, secondary, mark, category } = total;
	const active = value > 0 || (secondary !== undefined && secondary.count > 0);
	const Icon = mark?.icon;
	const card = (
		<StatTile
			variant={active ? "interactive" : "muted"}
			icon={
				Icon !== undefined &&
				mark !== undefined && (
					<Icon
						size={16}
						className={cn("shrink-0", active ? ACTIVITY_TONES[mark.tone] : "text-muted-foreground")}
					/>
				)
			}
			title={title}
			value={formatNumber(value)}
			qualifier={qualifier}
			detail={
				secondary === undefined ? undefined : (
					<p className="text-xs text-muted-foreground">
						{formatNumber(secondary.count)} {secondary.label}
					</p>
				)
			}
		/>
	);
	return active ? (
		<DetailStackLink
			entry={categoryLevel(category)}
			className={cn("flex w-full rounded-xl", FOCUS_RING)}
		>
			{card}
		</DetailStackLink>
	) : (
		card
	);
}
