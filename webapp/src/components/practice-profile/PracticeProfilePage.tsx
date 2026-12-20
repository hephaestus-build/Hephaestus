// The palette this page and its levels share is `webapp/DESIGN.md` § Practice surfaces palette.

import type { ReactNode } from "react";

import type { GroupRef, PracticeStanding, ProfileReviewRef } from "@/api/types.gen";
import { InfoLines, InfoTip } from "@/components/common/InfoTip";
import type { LoadState } from "@/components/common/panel-state";
import {
	PracticeTabsList,
	PracticeTabsRail,
	PracticeTabsTrigger,
} from "@/components/common/practice-tabs";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { PageHeader } from "@/components/layout/PageHeader";
import { Section } from "@/components/layout/Section";
import { isOpenFeedback } from "@/components/practice-vocabulary/feedback-state-defs";
import { GROUP_COLORS_NOTE } from "@/components/practice-vocabulary/group-visuals";
import {
	type CopyOnlyFeedbackCardEntry,
	type FeedbackRatingProps,
	isCopyOnly,
	PracticeFeedbackCard,
	type PracticeFeedbackCardEntry,
	PracticeFeedbackCardSkeleton,
	type WorkObservation,
} from "@/components/practice-vocabulary/PracticeFeedbackCard";
import { countPracticeStandings } from "@/components/practice-vocabulary/standing-counts";
import { Tabs, TabsContent } from "@/components/ui/tabs";

import { newestFirst } from "./practice-feedback-cards";
import { FeedbackEmpty, type FeedbackEmptyProps } from "./practice-profile-blocks";
import { FEEDBACK_TABS, type FeedbackTab, type PracticeTab } from "./practice-profile-search";
import {
	PRACTICE_PROFILE_INTRO,
	PRACTICE_PROFILE_TITLE,
	PracticeProfilePageHeader,
} from "./PracticeProfilePageHeader";
import { firstRunApplies, ProfileFirstRun, type ProfileFirstRunProps } from "./ProfileFirstRun";

export interface PracticeProfilePageProps {
	back?: ReactNode;
	/** The review the header's latest-review chip names; absent before the first review. */
	latestReview?: ProfileReviewRef;
	/** Every practice with a standing, for the header's overview ring. */
	practices: PracticeStanding[];
	/** The groups a card's group name can open; the header counts them. */
	groups: GroupRef[];
	/** The developer's practice feedback, open and resolved alike; the tabs split it by state. */
	feedbackCards: PracticeFeedbackCardEntry[];
	/**
	 * The cards whose words the page cannot show, while their copy on the work is live. They are no
	 * open feedback and resolved nothing, so only "All" lists them.
	 */
	copyOnlyCards?: CopyOnlyFeedbackCardEntry[];
	/**
	 * Wires one card's rating to wherever the ratings are kept; without it the cards cannot be
	 * rated.
	 */
	ratingProps?: (feedbackId: string) => FeedbackRatingProps;
	/**
	 * The copy of one piece of feedback on the work, drawn in its card. The route supplies it, since
	 * only the feedback's owner reads it; without it the cards show none. `copyOnly` is set for a card
	 * that shows only its copy, whose section then says nothing of the page keeping the feedback.
	 */
	renderCopy?: (feedbackId: string, copyOnly?: boolean) => ReactNode;
	renderCopyWhileClosed?: (feedbackId: string) => ReactNode;
	onOpenGroup?: (group: GroupRef) => void;
	/**
	 * Opens a practice's detail level from a feedback card. A practice named in the text opens on the
	 * level's default tab, the feedback written about it; the card's "Learn more about this practice"
	 * asks for the Guide tab, where the practice is explained.
	 */
	onOpenPractice?: (practiceSlug: string, tab?: PracticeTab) => void;
	/** Opens the observation behind a piece of work on a card, on its practice's Observations tab. */
	onOpenObservation?: (practiceSlug: string, work: WorkObservation) => void;
	/** The tab over the feedback cards, from the route's `feedback` search param. */
	feedbackTab: FeedbackTab;
	onFeedbackTabChange?: (tab: FeedbackTab) => void;
	/**
	 * What the page says while the reader has no feedback at all: why no review can run, a first
	 * review under way, or what starts one. Absent where the server's word is not known, such as
	 * before the overview loads; the plain empty tab speaks then.
	 */
	firstRun?: Omit<ProfileFirstRunProps, "reviewed">;
	state: LoadState;
}

/**
 * When a card appears and goes, beside the cards. Each card counts its own way out with the server's
 * number, so no number here can disagree with it.
 */
const CARDS_INFO = (
	<InfoTip
		label="About feedback cards"
		lead="A card appears when reviews find the same problem in at least two pieces of your work."
	>
		<InfoLines
			lines={[
				{
					term: "It resolves",
					text: "when enough pieces of your work in a row, reviewed after it, come back clean.",
				},
				{ term: "Feedback on one piece of work", text: "stays on that work." },
				{ term: "Group colors", text: GROUP_COLORS_NOTE },
			]}
		/>
	</InfoTip>
);

/** Two cards' worth of skeleton while the cards load: what fits above the fold under the header. */
const SKELETON_CARD_COUNT = 2;

const FEEDBACK_TAB_LABELS: Record<FeedbackTab, string> = {
	open: "Open",
	resolved: "Resolved and closed",
	all: "All",
};

const NO_OPEN_FEEDBACK: FeedbackEmptyProps = { title: "No open feedback yet" };

/** What a tab with no cards says where it differs from every other empty list of feedback. */
const EMPTY_TAB: Record<FeedbackTab, FeedbackEmptyProps> = {
	open: NO_OPEN_FEEDBACK,
	resolved: {
		title: "No resolved and closed feedback yet",
		description:
			"A card moves here once your work resolves it, you mark it yourself, or your workspace changes its practice.",
	},
	all: {},
};

type PageCard = PracticeFeedbackCardEntry | CopyOnlyFeedbackCardEntry;

/** When a card was written, or when it closed: the time the page orders it by. */
const NO_COPY_ONLY_CARDS: CopyOnlyFeedbackCardEntry[] = [];

const shownAt = (card: PageCard): Date => (isCopyOnly(card) ? card.preparedAt : card.timestamp);

/** The cards each tab lists, newest first. */
function feedbackCardsByTab(
	cards: PracticeFeedbackCardEntry[],
	copyOnly: CopyOnlyFeedbackCardEntry[],
): Record<FeedbackTab, PageCard[]> {
	return {
		open: newestFirst(cards.filter((card) => isOpenFeedback(card.state))),
		// A withdrawn card resolved nothing, so only "All" lists it.
		resolved: newestFirst(
			cards.filter((card) => !isOpenFeedback(card.state) && card.state !== "withdrawn"),
		),
		all: [...cards, ...copyOnly].sort((a, b) => shownAt(b).getTime() - shownAt(a).getTime()),
	};
}

export function PracticeProfilePage({
	back,
	latestReview,
	practices,
	groups,
	feedbackCards,
	copyOnlyCards = NO_COPY_ONLY_CARDS,
	ratingProps,
	renderCopy,
	renderCopyWhileClosed,
	onOpenGroup,
	onOpenPractice,
	onOpenObservation,
	feedbackTab,
	onFeedbackTabChange,
	firstRun,
	state,
}: PracticeProfilePageProps) {
	const openGroupBySlug = (groupSlug: string) => {
		const group = groups.find((candidate) => candidate.slug === groupSlug);
		if (group) {
			onOpenGroup?.(group);
		}
	};
	const cardsByTab = feedbackCardsByTab(feedbackCards, copyOnlyCards);
	const reviewed = latestReview !== undefined;
	const showFirstRun =
		firstRun !== undefined &&
		feedbackCards.length === 0 &&
		copyOnlyCards.length === 0 &&
		firstRunApplies(firstRun.readiness, reviewed, firstRun.activeReview);

	// The page's title and the alert: the header's "No practices set up yet" and a tab's "No feedback
	// yet" are claims about the workspace, and a failed load has none to make.
	if (state.status === "error") {
		return (
			<div className="mx-auto flex w-full max-w-6xl flex-col gap-6">
				<PageHeader
					back={back}
					title={PRACTICE_PROFILE_TITLE}
					description={PRACTICE_PROFILE_INTRO}
				/>
				<QueryErrorAlert
					error={state.error}
					title="We could not load your practices"
					pending={state.pending}
					onRetry={state.onRetry}
					className="max-w-xl"
				/>
			</div>
		);
	}
	const isLoading = state.status === "loading";

	return (
		<div className="mx-auto flex w-full max-w-6xl flex-col gap-6">
			{back}
			<PracticeProfilePageHeader
				latestReview={latestReview}
				attempt={firstRun?.activeReview ?? firstRun?.finishedWithoutObservations}
				counts={countPracticeStandings(practices)}
				practiceCount={practices.length}
				groupCount={groups.length}
				loading={isLoading}
			/>
			<Section size="lg" title="Your recurring feedback patterns" info={CARDS_INFO}>
				<Tabs
					value={feedbackTab}
					onValueChange={(next) => {
						const tab = FEEDBACK_TABS.find((candidate) => candidate === next);
						if (tab) {
							onFeedbackTabChange?.(tab);
						}
					}}
					className="gap-4"
				>
					<PracticeTabsRail>
						<PracticeTabsList aria-label="Feedback">
							{FEEDBACK_TABS.map((tab) => (
								<PracticeTabsTrigger
									key={tab}
									value={tab}
									count={isLoading ? undefined : cardsByTab[tab].length}
								>
									{FEEDBACK_TAB_LABELS[tab]}
								</PracticeTabsTrigger>
							))}
						</PracticeTabsList>
						<span className="pb-2 text-sm text-muted-foreground">Newest first</span>
					</PracticeTabsRail>
					{FEEDBACK_TABS.map((tab) => (
						<TabsContent key={tab} value={tab}>
							{/* Room between the cards, so each card's own edge is what parts them. */}
							<div className="flex flex-col gap-6" aria-busy={isLoading}>
								{isLoading &&
									Array.from({ length: SKELETON_CARD_COUNT }, (_, index) => (
										<PracticeFeedbackCardSkeleton key={index} />
									))}
								{!isLoading &&
									cardsByTab[tab].length === 0 &&
									(showFirstRun ? (
										<ProfileFirstRun {...firstRun} reviewed={reviewed} />
									) : (
										<FeedbackEmpty {...EMPTY_TAB[tab]} />
									))}
								{!isLoading &&
									cardsByTab[tab].map((card) =>
										isCopyOnly(card) ? (
											<PracticeFeedbackCard
												key={card.feedbackId}
												card={card}
												copy={renderCopy?.(card.feedbackId, true)}
												copyWhileClosed={renderCopyWhileClosed?.(card.feedbackId)}
											/>
										) : (
											<PracticeFeedbackCard
												key={card.feedbackId}
												card={card}
												{...ratingProps?.(card.feedbackId)}
												copy={renderCopy?.(card.feedbackId)}
												copyWhileClosed={renderCopyWhileClosed?.(card.feedbackId)}
												onLearnMore={
													onOpenPractice && (() => onOpenPractice(card.practiceSlug, "guide"))
												}
												onOpenPractice={onOpenPractice}
												onOpenGroup={onOpenGroup && openGroupBySlug}
												onOpenObservation={
													onOpenObservation &&
													((work) => onOpenObservation(card.practiceSlug, work))
												}
											/>
										),
									)}
							</div>
						</TabsContent>
					))}
				</Tabs>
			</Section>
		</div>
	);
}
