import { ClipboardCheckIcon } from "lucide-react";
import { Fragment } from "react";
import { Section } from "@/components/patterns/page/Section";
import { PracticeTextPill } from "@/domain/learning/PracticePill";

import { cn } from "cn";
import type { GroupRef, PracticeGroupStanding, PracticeStanding } from "@/api/types.gen";
import { PracticeTable, StandingCell } from "@/areas/reviews/checks/summary/PracticeTable";
import type { SortDirection } from "@/areas/reviews/vocabulary/practice-group-list-order";
import { PracticeGroupStandingRing } from "@/areas/reviews/vocabulary/PracticeGroupStandingRing";
import { countPracticeStandings } from "@/areas/reviews/vocabulary/standing-counts";
import { StandingCountsList } from "@/areas/reviews/vocabulary/StandingCountsList";
import { InfoTip } from "@/components/patterns/content/InfoTip";
import { PracticeTableRow, SubjectCell } from "@/components/patterns/results/RecordRow";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import { TableCell } from "@/components/ui/table";
import type { FeedbackTextSegment } from "@/domain/feedback/feedback-text";
import { FeedbackText } from "@/domain/feedback/FeedbackText";
import { GROUP_COLORS_NOTE, getGroupVisual, groupMark } from "@/domain/learning/group-visuals";
import { GroupName } from "@/domain/learning/GroupName";
import { ALL_PRACTICE_GROUPS, NO_PRACTICE_GROUPS } from "@/domain/learning/practice-group-text";
import type { LoadState } from "@/lib/panel-state";

import { FoldedPractices, FoldedStandingCell } from "./FoldedPractices";
import { groupHasNoStandingYet, groupNoStandingYetReason } from "./practice-folds";

export interface AllPracticeGroupsTableProps {
	/** Already sorted by the caller under `sort`. */
	groups: GroupRef[];
	standings: Record<string, PracticeGroupStanding | undefined>;
	practicesByGroup: Record<string, PracticeStanding[] | undefined>;
	sentences: Record<string, FeedbackTextSegment[][] | undefined>;
	/** The table sorts by standing only; any other column leaves the Standing header unsorted. */
	sort: SortDirection;
	/** Called with the sort a press on the Standing header asks for. */
	onSortChange: (sort: SortDirection) => void;
	onOpenGroup?: (group: GroupRef) => void;
	/** The group whose detail level is open over the page; its row stays marked. */
	openGroupSlug?: string;
	/** Opens a practice named inside a group's sentence. */
	onOpenPractice?: (practiceSlug: string) => void;
	state: LoadState;
	/**
	 * Groups with no practice to show: none added, or all switched off. They join the fold of groups
	 * with no standing yet, so the reader can still open them.
	 */
	emptyGroups?: GroupRef[];
	unassigned?: PracticeStanding[];
}

interface GroupRowProps {
	group: GroupRef;
	standing: PracticeGroupStanding | undefined;
	practices: PracticeStanding[];
	sentences?: FeedbackTextSegment[][];
	/**
	 * A row of the fold: the "No standing yet" badge alone, with no trend, ring or counts, since the
	 * fold already says why the group is there.
	 */
	folded?: boolean;
	open: boolean;
	onOpenGroup?: (group: GroupRef) => void;
	onOpenPractice?: (practiceSlug: string) => void;
}

function GroupRow({
	group,
	standing,
	practices,
	sentences = NO_SENTENCES,
	folded = false,
	open,
	onOpenGroup,
	onOpenPractice,
}: GroupRowProps) {
	const { Icon, pill } = getGroupVisual(group.icon, group.color);
	const counts = countPracticeStandings(practices);

	return (
		<PracticeTableRow
			open={open}
			link={
				onOpenGroup && {
					text: "Open group",
					name: group.name,
					onOpen: () => onOpenGroup(group),
				}
			}
		>
			{folded ? (
				<FoldedStandingCell reason={groupNoStandingYetReason(practices, standing?.standing)} />
			) : (
				<StandingCell
					standing={standing?.standing ?? "NOT_OBSERVED"}
					direction={standing?.direction ?? undefined}
					support={standing?.trendSupport ?? undefined}
					scope="group"
					basis={standing?.basis}
				/>
			)}

			{/* A folded row keeps the cells, empty, so its subject stays in its column. */}
			<TableCell className={cn(folded && STACKED_HIDDEN)}>
				{!folded && <PracticeGroupStandingRing counts={counts} size="sm" />}
			</TableCell>

			<TableCell className={cn(folded && STACKED_HIDDEN)}>
				{!folded && (
					<StandingCountsList counts={counts} size="sm" aria-label="Practices by standing" />
				)}
			</TableCell>

			<SubjectCell
				badge={<GroupName name={group.name} icon={Icon} pill={pill} />}
				sentences={sentences.map((segments, index) => (
					<FeedbackText
						key={index}
						segments={segments}
						onOpenPractice={onOpenPractice}
						// Every practice a row's sentences name is in that row's group: its label shows the icon.
						practiceGroup={groupMark({ Icon, pill })}
					/>
				))}
			/>
		</PracticeTableRow>
	);
}

const loadingRow = (
	<>
		<TableCell>
			<div className="flex flex-col items-start gap-1.5">
				<Skeleton className="h-5 w-32 rounded-full" />
				<Skeleton className="h-5 w-40" />
			</div>
		</TableCell>
		<TableCell>
			<Skeleton className="size-11 rounded-full" />
		</TableCell>
		<TableCell>
			<div className="flex flex-col gap-1">
				<Skeleton className="h-3 w-24" />
				<Skeleton className="h-3 w-20" />
			</div>
		</TableCell>
		<TableCell>
			<div className="flex flex-col items-start gap-2">
				<Skeleton className="h-5 w-48 rounded-full" />
				<Skeleton className="h-5 w-full max-w-md" />
			</div>
		</TableCell>
		<TableCell />
	</>
);

const NO_SENTENCES: FeedbackTextSegment[][] = [];

/** An empty cell leaves the stacked layout, where it would only add a gap. */
const STACKED_HIDDEN = "@max-[38rem]:hidden";

const NO_GROUPS: GroupRef[] = [];

/**
 * What a practice group is, beside the column's heading: the page names groups everywhere and
 * explains them nowhere else. The words are the vocabulary's (`practice-feedback-language.mdx`). In
 * the stacked layout the heading is for a screen reader only, so the (i) leaves it rather than take
 * a keyboard's focus out of sight.
 */
const PRACTICE_GROUP_INFO = (
	<InfoTip
		label="About practice groups"
		lead="A practice group is a named set of related practices."
		className="font-normal @max-[38rem]:hidden"
	>
		<p>Its row sums up your standing on them.</p>
	</InfoTip>
);

const HEADS = [{ label: <span className="sr-only">Practices by standing</span>, span: 2 }];

/**
 * Every practice group as one row: its standing and trend, a ring of its practices by standing
 * with the counts spelt out beside it, then the group and what moved inside it, one bullet per
 * move with every practice that made it as a pill. The Standing header is the table's one sort; a
 * row opens its group through the "Open group" at its end, and a practice's pill opens the
 * practice.
 */
export function AllPracticeGroupsTable({
	groups,
	standings,
	practicesByGroup,
	sentences,
	sort,
	onSortChange,
	onOpenGroup,
	openGroupSlug,
	onOpenPractice,
	state,
	emptyGroups = NO_GROUPS,
	unassigned,
}: AllPracticeGroupsTableProps) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load your practice groups"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}

	// Groups in which no practice has a standing yet, whether they never applied or no review has
	// reviewed them, leave the table for one folded line under it. A group with nothing in it has
	// nothing to act on, so it is folded away with them rather than left out: it still opens.
	const noStandingYet = [
		...groups.filter((group) => groupHasNoStandingYet(practicesByGroup[group.slug] ?? [])),
		...emptyGroups,
	];
	const shown = groups.filter((group) => !noStandingYet.includes(group));
	// Every group with practices sits in the fold: the workspace has practices, so "No practices set
	// up yet" would be wrong. The fold stands open instead and its own sentence says why. Groups
	// with no practices do not count: with only those, nothing is set up to review.
	const onlyFolded = shown.length === 0 && noStandingYet.length > emptyGroups.length;
	const renderGroupRow = (group: GroupRef, folded = false) => (
		<GroupRow
			group={group}
			standing={standings[group.slug]}
			practices={practicesByGroup[group.slug] ?? []}
			// A folded group shows as any group without data: no sentence of what moved.
			sentences={folded ? undefined : sentences[group.slug]}
			folded={folded}
			open={group.slug === openGroupSlug}
			onOpenGroup={onOpenGroup}
			onOpenPractice={onOpenPractice}
		/>
	);
	// The fold: a toggle row and the folded rows, as sections of the table itself, so they share its
	// columns.
	const fold = (columns: number) => (
		<FoldedPractices
			count={noStandingYet.length}
			noun="group"
			columns={columns}
			defaultOpen={onlyFolded}
		>
			{noStandingYet.map((group) => (
				<Fragment key={group.slug}>{renderGroupRow(group, true)}</Fragment>
			))}
		</FoldedPractices>
	);

	const unassignedPractices =
		state.status !== "loading" && unassigned && unassigned.length > 0 ? (
			<Section title="Unassigned">
				<ul className="flex flex-wrap gap-2">
					{unassigned.map((practice) => (
						<li key={practice.slug} className="max-w-full">
							<PracticeTextPill
								name={practice.name}
								onOpen={onOpenPractice && (() => onOpenPractice(practice.slug))}
							/>
						</li>
					))}
				</ul>
			</Section>
		) : null;
	if (unassignedPractices && groups.length + emptyGroups.length === 0) {
		return unassignedPractices;
	}
	return (
		<div className="flex flex-col gap-2">
			<PracticeTable
				aria-label={ALL_PRACTICE_GROUPS}
				sort={sort}
				onSortChange={onSortChange}
				heads={HEADS}
				subjectHead="Practice group"
				subjectInfo={PRACTICE_GROUP_INFO}
				rows={shown}
				rowKey={(group) => group.slug}
				renderRow={(group) => renderGroupRow(group)}
				empty={
					onlyFolded || unassignedPractices !== null
						? null
						: { icon: <ClipboardCheckIcon />, ...NO_PRACTICE_GROUPS }
				}
				loading={state.status === "loading"}
				loadingRow={loadingRow}
				sections={(columns) => (state.status === "loading" ? undefined : fold(columns))}
			/>
			{/* Only where colored group names are in the table. */}
			{state.status !== "loading" && groups.length + emptyGroups.length > 0 && (
				<p data-group-colors-note="" className="px-1 text-xs text-muted-foreground">
					{GROUP_COLORS_NOTE}
				</p>
			)}
			{unassignedPractices}
		</div>
	);
}
