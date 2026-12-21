import type { ReactNode } from "react";

import type {
	GroupRef,
	PracticeGroupStanding,
	PracticeStanding,
	ResultList,
} from "@/api/types.gen";
import type { PracticeGroupDetail } from "@/areas/reviews/hooks/use-practice-group-detail";
import { type LoadState, loadProps } from "@/components/common/panel-state";
import type { DetailStackEntry } from "@/components/layout/detail-drawer/detail-stack";
import { DetailDrawerStack } from "@/components/layout/detail-drawer/DetailDrawerStack";
import type { LevelPath } from "@/components/layout/detail-drawer/DetailPath";
import { levelPathAt } from "@/components/layout/detail-drawer/level-path";
import type { FeedbackTextSegment } from "@/components/practice-vocabulary/feedback-text";
import { ALL_PRACTICE_GROUPS } from "@/components/practice-vocabulary/practice-group-text";
import type {
	FeedbackRatingProps,
	PracticeFeedbackCardEntry,
	WorkObservation,
} from "@/components/practice-vocabulary/PracticeFeedbackCard";
import { hasText } from "@/lib/text";

import { AllPracticeGroupsLevel } from "./AllPracticeGroupsLevel";
import type { PracticeTab } from "./feedback-search";
import type { ObservationFilter, SelectedObservationState } from "./observation-filter";
import { practicePatternOf } from "./practice-pattern";
import {
	openLevelId,
	type PracticeProfileDetailLevelKind,
	REVIEWS_OF_YOUR_WORK,
} from "./practice-profile-search";
import { PracticeDetailLevel, type PracticeDetailLevelProps } from "./PracticeDetailLevel";
import { PracticePatternLine } from "./PracticePatternLine";

/** The selection inside an open level; each is cleared when its level closes. */
interface PracticeGroupDetailSelection {
	practiceTab?: PracticeTab;
	/**
	 * The observation a link asked for, read on its own so it shows whatever review pages have
	 * loaded. It opens alone; see `observation-filter.ts`.
	 */
	observation?: string;
	/** The Observations tab's text filter: words, work (such as "#15") and problems. */
	observationQuery?: string;
	/** The Observations tab's outcome filter. */
	observationOutcome?: ObservationFilter["outcome"];
	/** How far back the Observations tab reaches; absent is every observation. */
	observationSince?: ObservationFilter["since"];
	/** The feedback card a link asked for on the Feedback tab, by its feedback id: shown and marked. */
	feedbackCard?: string;
	/** The work an observation link narrowed the Observations tab to, by its id. */
	observationWork?: string;
}

/**
 * One sentence per practice of a group, keyed by slug; a practice without one shows only its
 * name.
 */
export interface GroupLevelOverview {
	practiceSentences?: Record<string, FeedbackTextSegment[][] | undefined>;
}

/** Where a level sits in the drawer, for a level the route draws. */
export interface DrawerLevel {
	nested: boolean;
	path: LevelPath;
}

/** The open group's level, as the drawer reads it from the stack and the page's state. */
export interface GroupLevel extends DrawerLevel, GroupLevelOverview {
	/** Absent for a slug the page does not list. */
	group?: GroupRef;
	standing?: PracticeGroupStanding;
	practices: PracticeStanding[];
	/** The practice whose level is open over the group's. */
	openPracticeSlug?: string;
	onOpenPractice: (practiceSlug: string) => void;
	/** The label beside a practice's name: the pattern of its open card, if it has one. */
	practiceLabel: (practiceSlug: string) => ReactNode;
	loading: boolean;
	error?: unknown;
	onRetry?: () => void;
	pending: boolean;
}

/** The parts of the practice level that the route draws: the standing, and the guidance. */
export type PracticeLevelParts = Pick<PracticeDetailLevelProps, "chips" | "guide" | "guidanceOnly">;

export interface PracticeGroupDetailDrawerProps {
	/** What the open group and practice levels show. */
	detail: PracticeGroupDetail;
	/**
	 * The parsed `detail` stack from the route's search params. The group level and, over it, the
	 * practice level are found by kind, so either may sit on the "All practice groups" level.
	 */
	detailStack: DetailStackEntry<PracticeProfileDetailLevelKind>[];
	/** The "All practice groups" level's table, which marks the group open over it. */
	allPracticeGroups: ReactNode;
	/** The open group's standing and its practices, as a level at the place the drawer gives it. */
	groupLevel: (level: GroupLevel) => ReactNode;
	/** Called with the depth to close down to. */
	onClose: (depth: number) => void;
	/** Pushes the practice level over the group. */
	onOpenPractice: (practiceSlug: string) => void;
	/** The groups the levels name, and the developer's standing in each. */
	groups: GroupRef[];
	/**
	 * The groups with no practice in them. A link to one opens its level, which says the group has
	 * no practices.
	 */
	emptyGroups?: GroupRef[];
	groupStandings: Record<string, PracticeGroupStanding | undefined>;
	/**
	 * The page's load state: a level shows nothing without the page's standings, so it waits and
	 * fails with them.
	 */
	state: LoadState;
	/** The developer's practice feedback, for the practice level's Feedback tab. */
	feedbackCards?: PracticeFeedbackCardEntry[];
	/** The practice level's standing and guidance, for the practice open in `detail`. */
	practiceParts: PracticeLevelParts;
	/**
	 * The sentence under each practice on a group's level; without it the rows show the practice
	 * alone.
	 */
	groupOverview?: (groupSlug: string) => GroupLevelOverview;
	/**
	 * Wires one card's rating to wherever the ratings are kept; without it the cards cannot be rated.
	 */
	ratingProps?: (feedbackId: string) => FeedbackRatingProps;
	/**
	 * The copy of one piece of feedback on the work, drawn in its card. The route supplies it, since
	 * only the feedback's owner reads it; without it the cards show none.
	 */
	renderCopy?: (feedbackId: string) => ReactNode;
	renderCopyWhileClosed?: (feedbackId: string) => ReactNode;
	/** Opens the observation behind a piece of work on a card, on its practice's Observations tab. */
	onOpenObservation?: (practiceSlug: string, work: WorkObservation) => void;
	/** The practice level's tab, from the route's search params; the route owns the navigation. */
	practiceTab: PracticeTab;
	/** The feedback card a link asked for on the practice level's Feedback tab. */
	markedFeedbackId?: string;
	renderObservation?: (result: ResultList) => ReactNode;
	/** The practice level's observation filter, from the route's search. */
	observationFilter?: ObservationFilter;
	/** The observation a link asked for, read on its own by the route. */
	selectedObservation?: SelectedObservationState;
	/** How many rows the practice level's feed draws while its first page loads. */
	skeletonRows: number;
	/** The reviews of the developer's work, as a level at the place the drawer gives it. */
	reviewsLevel: (level: DrawerLevel) => ReactNode;
	/** One review, as a level at the place the drawer gives it. */
	reviewLevel: (level: DrawerLevel) => ReactNode;
	/**
	 * Writes the selection in place — the tab is a view of the level, not a place — so Escape and
	 * Back leave the level in one step however many were opened.
	 */
	onSelectionChange: (selection: PracticeGroupDetailSelection) => void;
	/** What a level shows under its body, such as the way to the same group across the workspace. */
	levelFooter?: (entry: DetailStackEntry<PracticeProfileDetailLevelKind>) => ReactNode;
}

/** The page under the stack, as the first crumb of every level's path. */
const PAGE_LABEL = "Practice profile";

const NO_GROUPS: GroupRef[] = [];

/**
 * The detail drawer over the practice profile, addressed by the route's `detail` stack: the
 * "All practice groups" level, a practice-group level and, over it, a practice level.
 */
export function PracticeGroupDetailDrawer({
	detail,
	detailStack,
	allPracticeGroups,
	groupLevel,
	onClose,
	onOpenPractice,
	groups,
	emptyGroups = NO_GROUPS,
	groupStandings,
	state,
	feedbackCards,
	practiceParts,
	groupOverview,
	ratingProps,
	renderCopy,
	renderCopyWhileClosed,
	onOpenObservation,
	practiceTab,
	markedFeedbackId,
	renderObservation,
	observationFilter,
	selectedObservation,
	skeletonRows,
	reviewsLevel,
	reviewLevel,
	onSelectionChange,
	levelFooter,
}: PracticeGroupDetailDrawerProps) {
	const groupIndex = detailStack.findIndex((entry) => entry.kind === "practice-group");
	const openGroupSlug = openLevelId(detailStack, "practice-group");
	const openPracticeSlug = openLevelId(detailStack, "practice");
	const findGroup = (slug: string | undefined) =>
		groups.find((candidate) => candidate.slug === slug) ??
		emptyGroups.find((candidate) => candidate.slug === slug);
	const openGroup = findGroup(openGroupSlug);
	const openStanding = hasText(openGroupSlug) ? groupStandings[openGroupSlug] : undefined;
	const load = loadProps(state);
	// The label beside each practice of the group: the pattern of its open card.
	const practiceLabel = (practiceSlug: string) => {
		const pattern = practicePatternOf(feedbackCards ?? [], practiceSlug);
		return pattern && <PracticePatternLine pattern={pattern} />;
	};
	// A level behind is named by what it shows. The practice level is the deepest, so it is never
	// behind another.
	const labelOf = (entry: DetailStackEntry<PracticeProfileDetailLevelKind>): string => {
		switch (entry.kind) {
			case "practice-group": {
				return findGroup(entry.id)?.name ?? "Group";
			}
			case "practice": {
				return "Practice";
			}
			case "practice-groups": {
				return ALL_PRACTICE_GROUPS;
			}
			case "reviews": {
				return REVIEWS_OF_YOUR_WORK;
			}
			case "review": {
				return "Review";
			}
		}
	};
	const pathAt = levelPathAt(detailStack, { pageLabel: PAGE_LABEL, labelOf, onClose });

	return (
		<DetailDrawerStack stack={detailStack} onClose={onClose} footer={levelFooter}>
			{(entry, level): ReactNode => {
				switch (entry.kind) {
					case "practice-groups": {
						return (
							<AllPracticeGroupsLevel nested={level.nested} path={pathAt(level.depth)}>
								{allPracticeGroups}
							</AllPracticeGroupsLevel>
						);
					}
					case "practice-group": {
						return groupLevel({
							nested: level.nested,
							path: pathAt(level.depth),
							group: openGroup,
							standing: openStanding,
							practices: detail.practices,
							...(hasText(openGroupSlug) ? groupOverview?.(openGroupSlug) : undefined),
							openPracticeSlug,
							onOpenPractice,
							practiceLabel,
							...load,
						});
					}
					case "practice": {
						return (
							<PracticeDetailLevel
								nested={level.nested}
								path={pathAt(level.depth)}
								practice={detail.practice}
								described={detail.described}
								{...practiceParts}
								feed={detail.feed}
								renderObservation={renderObservation}
								observationFilter={observationFilter}
								onObservationFilterChange={(filter) =>
									onSelectionChange({
										observation: filter.observationId,
										observationQuery: filter.query,
										observationOutcome: filter.outcome,
										observationSince: filter.since,
										observationWork: filter.workId,
									})
								}
								selectedObservation={selectedObservation}
								feedbackCards={feedbackCards}
								ratingProps={ratingProps}
								renderCopy={renderCopy}
								renderCopyWhileClosed={renderCopyWhileClosed}
								onOpenObservation={onOpenObservation}
								skeletonRows={skeletonRows}
								// The group level is under the practice's whenever the group is known, so a
								// card's group name goes back to it.
								onOpenGroup={openGroup && (() => onClose(groupIndex + 1))}
								// The group under the practice's level, or the one its standing names when the
								// practice opened alone, as from a review.
								group={openGroup ?? findGroup(detail.practice?.groupSlug ?? undefined)}
								tab={practiceTab}
								markedFeedbackId={markedFeedbackId}
								onFeedbackArrivalShown={() => onSelectionChange({ feedbackCard: undefined })}
								onTabChange={(tab) => onSelectionChange({ practiceTab: tab })}
								responses={detail.responses}
								{...load}
							/>
						);
					}
					case "reviews": {
						return reviewsLevel({ nested: level.nested, path: pathAt(level.depth) });
					}
					case "review": {
						return reviewLevel({ nested: level.nested, path: pathAt(level.depth) });
					}
				}
			}}
		</DetailDrawerStack>
	);
}
