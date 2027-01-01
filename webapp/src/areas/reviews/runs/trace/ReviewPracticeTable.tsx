import { type ReactNode, useId, useState } from "react";

import { cn } from "cn";

import type { GroupRef, CheckList } from "@/api/types.gen";
import { AppliedFacetPills, listFacet } from "@/areas/reviews/vocabulary/AppliedFacetPills";
import { CHECK_MARK_DEFS } from "@/areas/reviews/vocabulary/check-mark-defs";
import { OPEN_ROW_BAR } from "@/areas/reviews/vocabulary/PracticeTable";
import { FilterToolbar } from "@/components/patterns/results/FilterToolbar";
import { ResultCount } from "@/components/patterns/results/ResultCount";
import { definitionFor, statusFacetOptions } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import {
	getGroupVisual,
	type GroupMark,
	groupMark,
	UNASSIGNED_GROUP_VISUAL,
} from "@/components/practice-vocabulary/group-visuals";
import { GroupName } from "@/components/practice-vocabulary/GroupName";
import { type Outcome, OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { PracticePill } from "@/components/practice-vocabulary/PracticePill";
import { StatusLabel, StatusTooltip } from "@/components/practice-vocabulary/StatusTooltip";
import { CurrentList, CurrentListItem } from "@/components/ui/current-list";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import {
	Select,
	SelectContent,
	SelectItems,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import {
	TableSkeleton,
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { nonEmpty } from "@/lib/search-params";
import { hasText } from "@/lib/text";

import { REVIEW_FILTER_MAX_LENGTH } from "./trace-format";

export interface ReviewPracticeFilters {
	group?: string;
	practice?: string;
	/** The outcomes the table keeps, or `undefined` for every outcome. */
	outcome?: Outcome[];
}

export interface ReviewPracticeTableProps {
	checks: CheckList[];
	groupOf: (practiceSlug: string) => GroupRef | undefined;
	filters: ReviewPracticeFilters;
	onFiltersChange: (filters: ReviewPracticeFilters) => void;
	onOpenPractice?: (practiceSlug: string) => void;
	emptyMessage: string;
	/**
	 * Link to this exact check in its practice. With it, the Check column holds only
	 * the link (and an admin's mark): the practice level shows the rest.
	 */
	checkLink?: (result: CheckList) => ReactNode;
	/**
	 * Each row's outcome as words, with a badge kept for an outcome that went wrong, and no tooltip
	 * stop: for a level that keeps its focus stops for what the reader acts on.
	 */
	plainState?: boolean;
	/**
	 * The check open over this table's level, from the address, so its row is marked after a
	 * reload too; a press on a row's link marks that row as well.
	 */
	openedCheckId?: string;
}

const UNGROUPED = "Unassigned";

/** The outcomes as the admin Checks tab offers them, with their icons. */
const OUTCOME_OPTIONS = statusFacetOptions(OUTCOME_DEFS);

export function ReviewPracticeTable({
	checks,
	groupOf,
	filters,
	onFiltersChange,
	onOpenPractice,
	emptyMessage,
	checkLink,
	plainState = false,
	openedCheckId,
}: ReviewPracticeTableProps) {
	const groupNameOf = (result: CheckList) => groupOf(result.practiceSlug)?.name ?? UNGROUPED;
	const groupNames = [...new Set(checks.map(groupNameOf))].sort((left, right) =>
		left.localeCompare(right),
	);

	const needle = filters.practice?.trim().toLowerCase() ?? "";
	const rows = checks.filter(
		(result) =>
			(!hasText(filters.group) || groupNameOf(result) === filters.group) &&
			(needle === "" || result.practiceName.toLowerCase().includes(needle)) &&
			(filters.outcome === undefined || filters.outcome.includes(result.outcome)),
	);
	const hasFilter = hasText(filters.group) || needle !== "" || filters.outcome !== undefined;
	const groupFilterId = useId();
	const practiceFilterId = useId();
	// The check the reader opened last: the level stays under the practice it opened, so its
	// row is still marked when the reader comes back.
	const [openedId, setOpenedId] = useState(openedCheckId);
	// A check the address opens over the level, such as after a reload, takes the mark.
	const [addressed, setAddressed] = useState(openedCheckId);
	if (openedCheckId !== addressed) {
		setAddressed(openedCheckId);
		if (openedCheckId !== undefined) {
			setOpenedId(openedCheckId);
		}
	}
	// The admin Checks tab's Outcome facet, as a chip: the control and its pills on a phone.
	const outcomeFacet = listFacet("Outcome", OUTCOME_OPTIONS, filters.outcome, (values) =>
		onFiltersChange({ ...filters, outcome: nonEmpty(values) }),
	);

	return (
		<div className="flex min-w-0 flex-col gap-3">
			<FilterToolbar hasFilter={hasFilter} onReset={() => onFiltersChange({})}>
				<div className="flex min-w-0 items-center gap-2">
					<Label
						id={`${groupFilterId}-label`}
						htmlFor={groupFilterId}
						className="shrink-0 text-muted-foreground"
					>
						Group
					</Label>
					<Select
						id={groupFilterId}
						items={[
							{ value: "", label: "All groups" },
							...groupNames.map((name) => ({ value: name, label: name })),
						]}
						value={filters.group ?? ""}
						onValueChange={(group) =>
							onFiltersChange({ ...filters, group: hasText(group) ? group : undefined })
						}
					>
						<SelectTrigger className="w-56">
							<SelectValue placeholder="All groups" />
						</SelectTrigger>
						<SelectContent aria-labelledby={`${groupFilterId}-label`} alignItemWithTrigger={false}>
							<SelectItems wrap />
						</SelectContent>
					</Select>
				</div>
				<div className="flex min-w-0 items-center gap-2">
					<Label htmlFor={practiceFilterId} className="shrink-0 text-muted-foreground">
						Practice
					</Label>
					<Input
						id={practiceFilterId}
						value={filters.practice ?? ""}
						maxLength={REVIEW_FILTER_MAX_LENGTH}
						placeholder="Filter by name"
						className="w-56 max-w-full"
						onChange={(event) =>
							onFiltersChange({
								...filters,
								practice: event.target.value === "" ? undefined : event.target.value,
							})
						}
					/>
				</div>
				{/* After the practice filters, in the columns' order. */}
				{outcomeFacet.control}
			</FilterToolbar>
			<AppliedFacetPills pills={outcomeFacet.pills} />
			{hasFilter && rows.length !== checks.length && (
				<ResultCount total={rows.length} noun={["check", "checks"]} hasFilter />
			)}
			<PracticesFrame>
				{rows.length === 0 && (
					<TableBody>
						<TableRow variant="static">
							<TableCell colSpan={COLUMN_COUNT} className="p-4 whitespace-normal">
								<p className="text-sm text-muted-foreground">
									{checks.length > 0 ? "No checks match your filters." : emptyMessage}
								</p>
							</TableCell>
						</TableRow>
					</TableBody>
				)}
				{/* One body per practice group under a gray heading that names the group, as the reviews
				    list heads its days: a row names only its practice. */}
				{byGroup(rows, groupOf).map(({ name, group, rows: groupRows }) => {
					const visual =
						group === undefined ? UNASSIGNED_GROUP_VISUAL : getGroupVisual(group.icon, group.color);
					return (
						<CurrentList key={name} currentId={openedId} render={<TableBody />}>
							<TableRow variant="static">
								{/* `border-t`: a body's last row drops its border, so the line above a group is
								    the heading's. In a stacked row it covers the row's padding. */}
								<th
									scope="rowgroup"
									colSpan={COLUMN_COUNT}
									className="border-t bg-sidebar px-2 py-1.5 text-left text-xs font-medium text-muted-foreground @max-2xl/table:col-span-full @max-2xl/table:-mx-4 @max-2xl/table:-my-3 @max-2xl/table:px-4"
								>
									{/* The group's name at the size a feedback card's head names it (text-sm), not the
									    row heading's small print. */}
									<GroupName
										name={name}
										icon={visual.Icon}
										pill={group === undefined ? undefined : visual.pill}
										className="text-sm"
									/>
								</th>
							</TableRow>
							{groupRows.map((result) => (
								<CheckRow
									key={result.id}
									result={result}
									practiceGroup={group === undefined ? undefined : groupMark(visual)}
									onOpenPractice={onOpenPractice}
									checkLink={checkLink}
									plainState={plainState}

									onOpened={() => setOpenedId(result.id)}
								/>
							))}
						</CurrentList>
					);
				})}
			</PracticesFrame>
		</div>
	);
}

/** The table's columns: Practice, Outcome and the row's link. */
const COLUMN_COUNT = 3;

interface ResultGroup {
	name: string;
	group: GroupRef | undefined;
	rows: CheckList[];
}

/**
 * The rows by practice group, the groups by name and the practices with no group last; each group
 * keeps the rows in the order given.
 */
function byGroup(
	rows: readonly CheckList[],
	groupOf: (practiceSlug: string) => GroupRef | undefined,
): ResultGroup[] {
	const groups = new Map<string, ResultGroup>();
	for (const result of rows) {
		const group = groupOf(result.practiceSlug);
		const name = group?.name ?? UNGROUPED;
		const known = groups.get(name);
		if (known === undefined) {
			groups.set(name, { name, group, rows: [result] });
		} else {
			known.rows.push(result);
		}
	}
	return [...groups.values()].sort(
		(left, right) =>
			Number(left.group === undefined) - Number(right.group === undefined) ||
			left.name.localeCompare(right.name),
	);
}

interface CheckRowProps {
	result: CheckList;
	/** The group's icon and color inside the practice's pill; without it the pill holds the name alone. */
	practiceGroup: GroupMark | undefined;
	onOpenPractice?: (practiceSlug: string) => void;
	checkLink?: (result: CheckList) => ReactNode;
	plainState: boolean;

	/** Called when the row's check is opened, from the link or the row. */
	onOpened: () => void;
}

function CheckRow({
	result,
	practiceGroup,
	onOpenPractice,
	checkLink,
	plainState,
	onOpened,
}: CheckRowProps) {
	return (
		// The row's hover lights its "Open check" link, as a record row lights its own.
		<CurrentListItem
			itemId={result.id}
			render={
				<TableRow
					// In a stacked row the accent bar runs along the row, not along its heading alone.
					className={cn(
						"group/row @max-2xl/table:relative",
						checkLink !== undefined && "cursor-pointer",
					)}
					// Every way to the check passes through its link, the row's forwarded press too.
					onClickCapture={(event) => {
						if (
							event.target instanceof Element &&
							event.target.closest("[data-check-link] a") !== null
						) {
							onOpened();
						}
					}}
					// A press anywhere on the row opens its check, as its link does. The link stays the
					// keyboard's way; a press on another control is that control's.
					onClick={
						checkLink === undefined
							? undefined
							: (event) => {
									if (
										event.target instanceof Element &&
										event.target.closest("a, button, input, select") !== null
									) {
										return;
									}
									event.currentTarget.querySelector<HTMLElement>("[data-check-link] a")?.click();
								}
					}
				/>
			}
		>
			{/* The practice names the row, so it leads it as the row's header, and carries the accent bar
			    of the row the reader came back from. */}
			<TableHead
				scope="row"
				variant="body"
				className={cn(
					OPEN_ROW_BAR,
					"align-middle font-normal whitespace-normal @max-2xl/table:static",
				)}
			>
				<span className="flex min-w-0 flex-col items-start gap-1">
					{/* The group heads the rows above; the row names the practice with its group's icon. */}
					<PracticePill
						name={result.practiceName}
						group={practiceGroup}
						onOpen={
							onOpenPractice === undefined ? undefined : () => onOpenPractice(result.practiceSlug)
						}
					/>
					{/* Where the check came from: a review before this one recorded it. */}
				</span>
			</TableHead>
			<TableCell label="Outcome" className="align-middle whitespace-normal">
				{/* An admin's mark belongs with the outcome it qualifies. */}
				<span className="flex flex-col items-start gap-1">
					<CheckOutcome outcome={result.outcome} plain={plainState} />
					{result.markedIncorrectAt !== undefined && (
						<StatusBadge def={CHECK_MARK_DEFS.INCORRECT} />
					)}
				</span>
			</TableCell>
			<TableCell className="text-right align-middle whitespace-normal">
				<span className="ml-auto flex max-w-lg min-w-0 flex-col items-end gap-1 text-sm text-pretty @max-2xl/table:ml-0 @max-2xl/table:items-start">
					{/* Where the check opens in its practice, the link is the cell: the practice level
					    shows its words, problems and next steps. */}
					{checkLink === undefined && (
						<>
							{hasText(result.summary) && (
								<span className="font-medium">{result.summary.trim()}</span>
							)}
							{result.problems.length > 0 && (
								<span className="text-muted-foreground">
									{`${result.problems.length} ${result.problems.length === 1 ? "problem" : "problems"}`}
								</span>
							)}
						</>
					)}
					{checkLink !== undefined && <span data-check-link>{checkLink(result)}</span>}
				</span>
			</TableCell>
		</CurrentListItem>
	);
}

function CheckOutcome({ outcome, plain }: { outcome: Outcome; plain: boolean }) {
	const def = definitionFor(OUTCOME_DEFS, outcome);
	if (plain) {
		return def.badgeVariant === "destructive" || def.badgeVariant === "warning" ? (
			<StatusBadge def={def} />
		) : (
			<StatusLabel def={def} />
		);
	}
	return (
		<StatusTooltip
			def={def}
			render={<button type="button" aria-label={def.label} />}
			className="cursor-help"
		>
			<StatusBadge def={def} />
		</StatusTooltip>
	);
}

const TABLE_LABEL = "Every practice in this review";

function PracticesFrame({
	busy = false,
	children,
}: {
	busy?: boolean;
	/** One `TableBody` per group, or the placeholder rows' body. */
	children: ReactNode;
}) {
	return (
		<div className="shrink-0 overflow-hidden rounded-xl border bg-background">
			<Table stacked aria-label={TABLE_LABEL} aria-busy={busy || undefined} className="min-w-152">
				<TableHeader>
					<TableRow>
						{/* The practice names the row, as the admin trace table orders it; the outcome follows in
						    a fixed width, so its badges line up. In the review's order: the Outcome filter above
						    narrows the rows instead. */}
						<TableHead scope="col" className="w-auto">
							Practice
						</TableHead>
						<TableHead scope="col" className="w-40">
							Outcome
						</TableHead>
						{/* The row's own link stands here, so the head names it for a screen reader only. */}
						<TableHead scope="col" className="text-right">
							<span className="sr-only">Check</span>
						</TableHead>
					</TableRow>
				</TableHeader>
				{children}
			</Table>
		</div>
	);
}

export function ReviewPracticeTableSkeleton({ rows }: { rows: number }) {
	return (
		<PracticesFrame busy>
			<TableSkeleton rows={rows} columns={["w-40", "w-20", "w-64"]} />
		</PracticesFrame>
	);
}
