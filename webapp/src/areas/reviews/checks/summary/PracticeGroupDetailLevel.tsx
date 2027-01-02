import { ClipboardCheckIcon } from "lucide-react";
import { Fragment, type ReactNode, useState } from "react";

import { cn } from "cn";

import type { GroupRef, PracticeGroupStanding, PracticeStanding } from "@/api/types.gen";
import { PracticeTable, StandingCell } from "@/areas/reviews/checks/summary/PracticeTable";
import {
	DEFAULT_PRACTICE_GROUP_SORT,
	sortByStanding,
} from "@/areas/reviews/vocabulary/practice-group-list-order";
import { isSettledStanding } from "@/areas/reviews/vocabulary/practice-group-standing-defs";
import { countPracticeStandings } from "@/areas/reviews/vocabulary/standing-counts";
import { StandingBadge, TrendNote } from "@/areas/reviews/vocabulary/StandingBadge";
import { StandingBasisNote } from "@/areas/reviews/vocabulary/StandingBasisNote";
import { StandingSummaryBox } from "@/areas/reviews/vocabulary/StandingSummaryBox";
import { InfoTip } from "@/components/patterns/content/InfoTip";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { Section } from "@/components/patterns/page/Section";
import { PracticeTableRow, SubjectCell } from "@/components/patterns/results/RecordRow";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { DrawerBody } from "@/components/ui/drawer";
import { Separator } from "@/components/ui/separator";
import { Skeleton } from "@/components/ui/skeleton";
import { TableCell } from "@/components/ui/table";
import { count, type FeedbackTextSegment } from "@/domain/feedback/feedback-text";
import { FeedbackText } from "@/domain/feedback/FeedbackText";
import {
	getGroupVisual,
	groupMark,
	UNASSIGNED_GROUP_VISUAL,
} from "@/domain/learning/group-visuals";
import { PracticePill } from "@/domain/learning/PracticePill";
import type { LoadState } from "@/lib/panel-state";
import { rendersContent } from "@/lib/react-node";
import { capitalise, hasText } from "@/lib/text";

import { EmptyState } from "@/components/patterns/status/EmptyState";
import { PracticeLead } from "@/domain/learning/PracticeLead";
import { FoldedPractices, FoldedStandingCell, NoStandingYetBadge } from "./FoldedPractices";
import {
	groupHasNoStandingYet,
	groupNoStandingYetReason,
	practiceNoStandingYetReason,
	splitFoldedPractices,
} from "./practice-folds";
import { NoSuchGroup } from "./practice-profile-blocks";

export interface PracticeGroupDetailLevelProps {
	nested?: boolean;
	/** Where the level sits, from the drawer. */
	path: LevelPath;
	group?: GroupRef;
	standing?: PracticeGroupStanding;
	/** The group's practices, as the standings carry them; left out while they load. */
	practices?: PracticeStanding[];
	/**
	 * One sentence per practice under its pill, keyed by slug; a practice without one shows only
	 * the pill.
	 */
	practiceSentences?: Record<string, FeedbackTextSegment[][] | undefined>;
	/** Opens the practice's own level over this one. */
	onOpenPractice?: (practiceSlug: string) => void;
	/** The practice whose level is open over this one; its row stays marked. */
	openPracticeSlug?: string;
	state: LoadState;
	/**
	 * The label beside a practice's name, on the line of its standing, such as the pattern of its
	 * open card; nothing for a practice without one. A folded row shows none.
	 */
	practiceLabel?: (practiceSlug: string) => ReactNode;
}

// A group can hold practices that only people review, which never reach this table, so the words
// claim no reviewed practice rather than no practice at all.
const NO_PRACTICES_YET = {
	icon: <ClipboardCheckIcon />,
	title: "No reviewed practices yet",
	description: "Practices in this group appear here once reviews of your work check them.",
};

const practiceCountLabel = (n: number) =>
	capitalise(`${count(n, "practice", "practices")} in this group`);

/**
 * A practice row's shape while the practices load: the badge and chip, the pill and its sentence,
 * the link.
 */
const loadingRow = (
	<>
		<TableCell>
			<div className="flex flex-col items-start gap-1.5">
				<Skeleton className="h-5 w-32 rounded-full" />
				<Skeleton className="h-5 w-40" />
			</div>
		</TableCell>
		<TableCell>
			<div className="flex flex-col items-start gap-2">
				<Skeleton className="h-5 w-56 rounded-full" />
				<Skeleton className="h-5 w-72 max-w-full" />
			</div>
		</TableCell>
		<TableCell>
			<Skeleton className="ml-auto h-5 w-24" />
		</TableCell>
	</>
);

/** Each practice row carries the group's icon in its color, so a row reads as part of this group. */
function rowGroupMark(group?: GroupRef) {
	return group === undefined ? undefined : groupMark(getGroupVisual(group.icon, group.color));
}

const NO_SENTENCES: NonNullable<PracticeGroupDetailLevelProps["practiceSentences"]> = {};

/**
 * The group's standing beside its title. A group with no standing yet reads as its folded row
 * does: one "No standing yet", with why behind it, from the same practices that fold the row.
 */
function GroupStandingChips({
	standing,
	practices,
}: {
	standing?: PracticeGroupStanding;
	practices: readonly PracticeStanding[];
}) {
	if (
		!isSettledStanding(standing?.standing ?? "NOT_OBSERVED") ||
		groupHasNoStandingYet(practices)
	) {
		// With no standing there is nothing to compare, and the trend chip says so with its sentence.
		return (
			<span className="inline-flex flex-wrap items-center gap-x-5 gap-y-2">
				<NoStandingYetBadge reason={groupNoStandingYetReason(practices, standing?.standing)} />
				<TrendNote scope="group" />
			</span>
		);
	}
	return (
		<>
			{/* A little more room between the standing and its trend, so they read as two facts. */}
			<span className="inline-flex flex-wrap items-center gap-x-5 gap-y-2">
				<StandingBadge
					standing={standing?.standing ?? "NOT_OBSERVED"}
					scope="group"
					support={standing?.trendSupport ?? undefined}
				/>
				<TrendNote
					direction={standing?.direction ?? undefined}
					support={standing?.trendSupport ?? undefined}
					scope="group"
				/>
			</span>
			<StandingBasisNote basis={standing?.basis} />
		</>
	);
}

export function PracticeGroupDetailLevel({
	nested,
	path,
	group,
	standing,
	practices,
	practiceSentences = NO_SENTENCES,
	onOpenPractice,
	openPracticeSlug,
	state,
	practiceLabel,
}: PracticeGroupDetailLevelProps) {
	const loading = state.status === "loading";
	const practiceCount = practices?.length ?? 0;
	// A group with no practices has no standing to name and nothing to count.
	const showsStanding = group !== undefined && (loading || practiceCount > 0);
	const counts = countPracticeStandings(practices ?? []);
	const rowMark = rowGroupMark(group);
	// The group's color without its pill's ground, as `GroupName` draws it; muted for no group.
	const heading = rowMark ?? groupMark(UNASSIGNED_GROUP_VISUAL);
	// The table's sort is this level's alone: it is not a place a reader returns to by URL.
	const [sort, setSort] = useState(DEFAULT_PRACTICE_GROUP_SORT);
	// Practices with no standing yet, whether they never applied or no review has reviewed them, leave
	// the table for one folded line under it.
	const { shown: settled, noStandingYet } = splitFoldedPractices(practices ?? []);
	// Every practice of the group sits in the fold: the group has practices, so "No practices yet"
	// would be wrong. The fold stands open instead and its own sentence says why.
	const onlyFolded = settled.length === 0 && noStandingYet.length > 0;
	const byStanding = (rows: readonly PracticeStanding[]) =>
		sortByStanding(
			rows,
			sort,
			(practice) => practice.standing,
			(left, right) => left.name.localeCompare(right.name),
		);
	// A folded practice shows as any practice without data: its standing alone, no label and no
	// sentence of what moved.
	const renderPracticeRow = (practice: PracticeStanding, folded = false) => {
		const label = folded ? undefined : practiceLabel?.(practice.slug);
		const sentences = folded ? undefined : practiceSentences[practice.slug];
		return (
			<PracticeTableRow
				open={practice.slug === openPracticeSlug}
				link={
					onOpenPractice && {
						text: "Open practice",
						name: practice.name,
						onOpen: () => onOpenPractice(practice.slug),
					}
				}
			>
				{folded ? (
					<FoldedStandingCell reason={practiceNoStandingYetReason(practice)} />
				) : (
					<StandingCell
						standing={practice.standing}
						direction={practice.direction ?? undefined}
						support={practice.trendSupport ?? undefined}
						scope="practice"
						basis={practice.basis}
					/>
				)}
				<SubjectCell
					badge={
						rendersContent(label) ? (
							// The label on the first line of the row, beside the name and level with
							// the standing, so the two columns open on the same fact.
							<span className="flex flex-wrap items-center gap-2">
								<PracticePill name={practice.name} ink={rowMark?.ink} />
								{label}
							</span>
						) : (
							<PracticePill name={practice.name} ink={rowMark?.ink} />
						)
					}
					sentences={sentences?.map((segments, index) => (
						<FeedbackText key={index} segments={segments} />
					))}
				/>
			</PracticeTableRow>
		);
	};
	// The fold: a toggle row and the folded rows, as sections of the table itself, so they share its
	// columns.
	const fold = (columns: number) => (
		<FoldedPractices
			count={noStandingYet.length}
			noun="practice"
			columns={columns}
			defaultOpen={onlyFolded}
		>
			{byStanding(noStandingYet).map((practice) => (
				<Fragment key={practice.slug}>{renderPracticeRow(practice, true)}</Fragment>
			))}
		</FoldedPractices>
	);
	// One table for both states: while loading it draws its rows' shape, so the level does not
	// jump when they land.
	const practicesTable = (
		<PracticeTable
			aria-label="Practices in this group"
			sort={sort}
			onSortChange={setSort}
			subjectHead="Practice"
			rows={byStanding(settled)}
			rowKey={(practice) => practice.slug}
			renderRow={(practice) => renderPracticeRow(practice)}
			empty={onlyFolded ? null : NO_PRACTICES_YET}
			loading={loading}
			loadingRow={loadingRow}
			sections={(columns) => (loading ? undefined : fold(columns))}
		/>
	);

	let body: ReactNode;
	if (loading) {
		body = practicesTable;
	} else if (state.status === "error") {
		body = (
			<QueryErrorAlert
				{...state}
				title={
					group
						? `We could not load your standing for ${group.name}`
						: "We could not load this practice group"
				}
			/>
		);
	} else if (group && practiceCount === 0) {
		// The page folds such a group; its row or a link to it lands here rather than on an empty table.
		body = (
			<EmptyState
				icon={<ClipboardCheckIcon />}
				title="No reviewed practices"
				description="Nothing in it is reviewed in this workspace, so there is nothing to show yet."
			/>
		);
	} else if (group) {
		body = (
			<Section
				size="lg"
				title="Practices in this group"
				info={
					<InfoTip
						label="About this list"
						lead="Each practice of this group, with your standing and trend."
					>
						<p>Open one for the work behind it.</p>
					</InfoTip>
				}
			>
				{practicesTable}
			</Section>
		);
	} else {
		body = <NoSuchGroup />;
	}

	return (
		<>
			<LevelHeader
				nested={nested}
				path={path}
				current="Group"
				// As the group is named in the All practice groups table, its icon and name in its
				// color, at the heading's size.
				// The full name as the node's own title, as the header's three-line limit can cut it short.
				title={
					<span title={group?.name ?? "Practice group"} className={heading.ink}>
						{group?.name ?? "Practice group"}
					</span>
				}
				mark={<heading.Icon aria-hidden className={cn("size-6 shrink-0", heading.ink)} />}
				// No chips while the group loads: an unread standing is not "No standing yet".
				chips={
					showsStanding &&
					!loading && <GroupStandingChips standing={standing} practices={practices ?? []} />
				}
				aside={
					showsStanding ? (
						<StandingSummaryBox
							label={practiceCountLabel(practiceCount)}
							counts={counts}
							loading={loading}
							className="w-full sm:w-auto"
						/>
					) : undefined
				}
			/>
			<DrawerBody className="flex flex-col gap-6 pt-2">
				{/* The line under the header, with the room on each side that the blocks below keep
				    between them. */}
				<Separator />
				{hasText(standing?.groupDescription) && (
					<PracticeLead>{standing.groupDescription}</PracticeLead>
				)}
				{body}
			</DrawerBody>
		</>
	);
}
