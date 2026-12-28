import { type ReactNode, useEffect, useEffectEvent, useRef, useState } from "react";

import type { GroupRef, PracticeStanding, ReviewedPractice } from "@/api/types.gen";
import { ArrivalHighlight } from "@/areas/mentor/feedback/ArrivalHighlight";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import {
	LineTabsRail,
	LineTabsSkeleton,
	LineTabCount,
} from "@/components/patterns/details/LineTabsRail";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { isOpenFeedback } from "@/components/practice-vocabulary/feedback-state-defs";
import { getGroupVisual, groupMark } from "@/components/practice-vocabulary/group-visuals";
import {
	type FeedbackRatingProps,
	PracticeFeedbackCard,
	type PracticeFeedbackCardEntry,
	PracticeFeedbackCardSkeleton,
	type WorkObservation,
} from "@/components/practice-vocabulary/PracticeFeedbackCard";
import { PracticeTitle } from "@/components/practice-vocabulary/PracticePill";
import { Button } from "@/components/ui/button";
import { CurrentList, CurrentListItem } from "@/components/ui/current-list";
import { DrawerBody } from "@/components/ui/drawer";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { useMediaQuery } from "@/hooks/use-media-query";
import type { LoadState } from "@/lib/panel-state";

import { MessageSquareTextIcon } from "lucide-react";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { DEFAULT_PRACTICE_TAB, PRACTICE_TABS, type PracticeTab } from "./feedback-search";
import { CARD_GUIDANCE, newestFirst } from "./practice-feedback-cards";

const TAB_LABELS: Record<PracticeTab, string> = {
	feedback: "Feedback",
	results: "Observations",
	guide: "Guide",
};

export interface PracticeDetailLevelProps {
	nested?: boolean;
	/**
	 * Where the level sits, from the drawer: the path is what names the group this practice is in.
	 */
	path: LevelPath;
	/** Returns to the group's level under this one; a card's group name is a link only with it. */
	onOpenGroup?: () => void;
	/** The feedback card a link asked for: the Feedback tab scrolls to it and washes it once. */
	markedFeedbackId?: string;
	/** Called as soon as that card arrives, so the address lets go of it and nothing replays it. */
	onFeedbackArrivalShown?: () => void;
	/** The practice's group, whose icon leads the heading; without it the heading is the name alone. */
	group?: GroupRef;
	/**
	 * The practice, as the standings carry it: the catalog's words and where the reader stands.
	 * Absent for a practice with no standing, which the level shows from `guidanceOnly`.
	 */
	practice?: PracticeStanding;
	/** The name of a practice with no standing, from the workspace's catalog. */
	described?: Pick<ReviewedPractice, "name">;
	/** Where the reader stands on the practice, beside the level's title. */
	chips?: ReactNode;
	/**
	 * The Guide tab's content: the introduction, its picture and any guide, which load on their own
	 * after the standing. Absent where the practice has nothing to explain; the level then has no
	 * Guide tab.
	 */
	guide?: ReactNode;
	/**
	 * What the level shows for a practice with no standing and no observation asked for: its
	 * guidance, or why that cannot be shown yet.
	 */
	guidanceOnly?: ReactNode;
	/**
	 * The tab asked for, from the route's `practiceTab` search param. Guide on a practice with
	 * nothing to explain shows the feedback.
	 */
	tab: PracticeTab;
	onTabChange?: (tab: PracticeTab) => void;
	/** The Observations tab, which the route draws from the review history. */
	observations: PracticeObservationsTab;
	/**
	 * The span the level shows, which narrows the Feedback tab's cards and the Observations tab
	 * alike. Without it the level shows every card and offers no timeframe.
	 */
	timeframe?: PracticeTimeframe;
	feedbackContent?: ReactNode;
	feedbackCount?: number;
	/** The developer's practice feedback; the level shows the cards written about this practice. */
	feedbackCards?: PracticeFeedbackCardEntry[];
	/**
	 * Wires one card's rating to wherever the ratings are kept; without it the cards cannot be
	 * rated.
	 */
	ratingProps?: (feedbackId: string) => FeedbackRatingProps;
	/**
	 * The copy of one piece of feedback on the work, drawn in its card. The route supplies it, since
	 * only the feedback's owner reads it; without it the cards show none.
	 */
	renderCopy?: (feedbackId: string) => ReactNode;
	/** Opens the observation behind a piece of work on a card, on its practice's Observations tab. */
	onOpenObservation?: (practiceSlug: string, work: WorkObservation) => void;
	state: LoadState;
}

/** The practice level's Observations tab, as the route draws it. */
export interface PracticeObservationsTab {
	/** The tab's panel: the practice's observations in one history. */
	content: ReactNode;
	/** The number beside the tab's name; absent while the history cannot be counted exactly. */
	count?: number;
	/** What the tab shows while the level loads. */
	skeleton: ReactNode;
	/**
	 * A link asked for one observation: the level shows its tabs for it, also for a practice with no
	 * standing.
	 */
	asked: boolean;
}

/** The span the practice level shows, as the route draws and reads it. */
export interface PracticeTimeframe {
	/** The control right of the tabs, on the Feedback and Observations tabs. */
	control: ReactNode;
	/** Where the span starts; absent for all time. */
	since?: Date;
	/** Widens the span to all time: the way back where it hid every card. */
	onShowAllTime: () => void;
}

/**
 * The feedback written about one practice: the one open card it carries (a practice has one live
 * card, so the newest is the one), and the cards the work resolved, newest first.
 */
function feedbackCardsOf(cards: PracticeFeedbackCardEntry[], practiceSlug: string) {
	const own = newestFirst(cards.filter((card) => card.practiceSlug === practiceSlug));
	return {
		open: own.find((card) => isOpenFeedback(card.state)),
		resolved: own.filter((card) => !isOpenFeedback(card.state) && card.state !== "withdrawn"),
	};
}

const NO_CARDS: PracticeFeedbackCardEntry[] = [];

export function PracticeDetailLevel({
	nested,
	path,
	onOpenGroup,
	markedFeedbackId,
	onFeedbackArrivalShown,
	group,
	practice,
	described,
	chips,
	guide,
	guidanceOnly,
	tab,
	onTabChange,
	observations,
	timeframe,
	feedbackContent,
	feedbackCount,
	feedbackCards = NO_CARDS,
	ratingProps,
	renderCopy,
	onOpenObservation,
	state,
}: PracticeDetailLevelProps) {
	const keptCard = useKeptCard(markedFeedbackId);
	const feedback = withinTimeframe(
		practice ? feedbackCardsOf(feedbackCards, practice.slug) : { open: undefined, resolved: [] },
		timeframe?.since,
		keptCard,
	);
	// Each tab counts what it shows, its filters and the timeframe applied, so the number beside a
	// tab's name is the one count. Feedback arrives whole; the Observations tab brings its own count.
	const counts: Partial<Record<PracticeTab, number>> = {
		results: observations.count,
		feedback:
			feedbackContent === undefined
				? (feedback.open ? 1 : 0) + feedback.resolved.length
				: feedbackCount,
	};
	// The Guide tab holds the introduction, its picture and any guide, so the feedback and the
	// observations each lead their own tab. A practice with none of them has no Guide tab, and a link
	// to it lands on the feedback.
	const hasGuide = guide !== undefined;
	const tabs = PRACTICE_TABS.filter((candidate) => candidate !== "guide" || hasGuide);
	const shownTab = tabs.includes(tab) ? tab : DEFAULT_PRACTICE_TAB;

	let body: ReactNode;
	if (state.status === "loading") {
		body = (
			// The tabs and the one they open on, as they will be laid out.
			<div className="flex flex-col gap-4">
				<LineTabsSkeleton tabs={tabs.length} />
				{shownTab === "results" ? (
					observations.skeleton
				) : (
					<div className="flex flex-col gap-2.5" aria-busy="true">
						<span className="sr-only">Loading feedback…</span>
						<PracticeFeedbackCardSkeleton />
					</div>
				)}
			</div>
		);
	} else if (state.status === "error") {
		body = (
			<QueryErrorAlert
				{...state}
				title={
					practice
						? `We could not load your standing for ${practice.name}`
						: "We could not load this practice"
				}
			/>
		);
	} else if (practice || observations.asked) {
		body = (
			<Tabs
				value={shownTab}
				onValueChange={(next) => {
					const chosen = tabs.find((candidate) => candidate === next);
					if (chosen) {
						onTabChange?.(chosen);
					}
				}}
				className="gap-4"
			>
				<LineTabsRail>
					<TabsList variant="line" aria-label="Practice">
						{tabs.map((candidate) => (
							<TabsTrigger key={candidate} value={candidate}>
								{TAB_LABELS[candidate]}
								<LineTabCount count={counts[candidate]} />
							</TabsTrigger>
						))}
					</TabsList>
					{/* Right of the tabs, the span the level shows: it narrows the Feedback tab's cards and the
					    Observations tab alike, as the reviews list's timeframe narrows its list. The Guide tab
					    does not change over time, so it shows no timeframe. */}
					{timeframe !== undefined && shownTab !== "guide" && (
						<div className="pb-1.5">{timeframe.control}</div>
					)}
				</LineTabsRail>
				<TabsContent value="feedback">
					{feedbackContent ?? (
						<PracticeFeedbackSection
							feedback={feedback}
							onShowAllTime={feedback.hiddenByTime ? timeframe?.onShowAllTime : undefined}
							ratingProps={ratingProps}
							renderCopy={renderCopy}
							onOpenObservation={onOpenObservation}
							onOpenGroup={onOpenGroup}
							markedFeedbackId={markedFeedbackId}
							onFeedbackArrivalShown={onFeedbackArrivalShown}
						/>
					)}
				</TabsContent>
				<TabsContent value="results">{observations.content}</TabsContent>
				{hasGuide && <TabsContent value="guide">{guide}</TabsContent>}
			</Tabs>
		);
	} else {
		body = guidanceOnly;
	}

	return (
		<>
			<LevelHeader
				nested={nested}
				path={path}
				current="Practice"
				// The group's icon and the name, as in the group's table, without that table's gray pill.
				title={
					<PracticeTitle
						name={practice?.name ?? described?.name ?? "Practice"}
						group={
							group === undefined ? undefined : groupMark(getGroupVisual(group.icon, group.color))
						}
					/>
				}
				chips={chips}
			/>
			<DrawerBody className="flex flex-col gap-6 pt-2">{body}</DrawerBody>
		</>
	);
}

/**
 * The Feedback tab: the practice's one open card, then the cards the work resolved. Its tab says
 * what it holds, so the panel has no heading of its own.
 */
function PracticeFeedbackSection({
	feedback,
	ratingProps,
	renderCopy,
	onOpenObservation,
	onOpenGroup,
	markedFeedbackId,
	onFeedbackArrivalShown,
	onShowAllTime,
}: {
	feedback: TimeframedFeedback;
	/** Set when the timeframe hid every card: the empty tab then offers all time. */
	onShowAllTime?: () => void;
	ratingProps?: (feedbackId: string) => FeedbackRatingProps;
	renderCopy?: (feedbackId: string) => ReactNode;
	onOpenObservation?: (practiceSlug: string, work: WorkObservation) => void;
	onOpenGroup?: () => void;
	markedFeedbackId?: string;
	onFeedbackArrivalShown?: () => void;
}) {
	// The arrival is this mount's: kept here, while the address lets go of the id at once, so a
	// later visit to the tab (Observations and back) does not play it again. A new link arrives with
	// the id again and plays it again. The card it marked keeps its wrapper after the sheen, so the
	// card is not remounted and keeps any focus inside it.
	const [seen, setSeen] = useState(markedFeedbackId);
	const target = useRef<HTMLDivElement>(null);
	const [arriving, setArriving] = useState(markedFeedbackId);
	if (markedFeedbackId !== seen) {
		setSeen(markedFeedbackId);
		if (markedFeedbackId !== undefined) {
			setArriving(markedFeedbackId);
		}
	}
	const arrived = useEffectEvent(() => onFeedbackArrivalShown?.());
	useEffect(() => {
		if (markedFeedbackId !== undefined) {
			arrived();
		}
	}, [markedFeedbackId]);
	const reduceMotion = useMediaQuery("(prefers-reduced-motion: reduce)");
	const scroll = useEffectEvent(() =>
		target.current?.scrollIntoView({ block: "center", behavior: reduceMotion ? "auto" : "smooth" }),
	);
	useEffect(() => {
		if (arriving !== undefined) {
			scroll();
		}
	}, [arriving]);
	const feedbackCard = (card: PracticeFeedbackCardEntry) => (
		<CurrentListItem
			key={card.feedbackId}
			itemId={card.feedbackId}
			render={
				<div
					ref={card.feedbackId === arriving ? target : undefined}
					className="relative rounded-xl"
				/>
			}
		>
			{({ current }) => (
				<>
					{current && <ArrivalHighlight onDone={() => setArriving(undefined)} />}
					<PracticeFeedbackCard
						card={card}
						{...ratingProps?.(card.feedbackId)}
						copy={renderCopy?.(card.feedbackId)}
						onOpenGroup={onOpenGroup && (() => onOpenGroup())}
						onOpenObservation={
							onOpenObservation && ((work) => onOpenObservation(card.practiceSlug, work))
						}
					/>
				</>
			)}
		</CurrentListItem>
	);
	return (
		<div className="flex min-w-0 flex-col gap-4">
			{arriving !== undefined &&
				feedback.open?.feedbackId !== arriving &&
				!feedback.resolved.some((card) => card.feedbackId === arriving) && (
					// The page lists the newest cards and drops a closed one a month after it closed: a link
					// may ask for one it no longer holds, and says so rather than mark nothing.
					<p data-marked-feedback-missing="" className="text-sm text-muted-foreground">
						This feedback is no longer listed. Closed cards usually stay here for 30 days.
					</p>
				)}
			{feedback.open === undefined && feedback.resolved.length === 0 ? (
				<NoFeedbackShown onShowAllTime={onShowAllTime} />
			) : (
				<CurrentList currentId={arriving} render={<div className="flex flex-col gap-6" />}>
					{feedback.open && (
						<Section size="label" title="Current feedback" level={3}>
							{feedbackCard(feedback.open)}
						</Section>
					)}
					{feedback.resolved.length > 0 && (
						<Section size="label" title="Resolved feedback" level={3}>
							<div className="flex flex-col gap-6">{feedback.resolved.map(feedbackCard)}</div>
						</Section>
					)}
				</CurrentList>
			)}
		</div>
	);
}

/**
 * The card a link arrived at stays listed for the rest of this visit, whatever the timeframe: the
 * address lets go of its id at once (so the arrival sheen never replays), and the level keeps it
 * here. A new link replaces it.
 */
function useKeptCard(markedFeedbackId: string | undefined): string | undefined {
	const [keptCard, setKeptCard] = useState(markedFeedbackId);
	if (markedFeedbackId !== undefined && markedFeedbackId !== keptCard) {
		setKeptCard(markedFeedbackId);
	}
	return keptCard;
}

/**
 * The cards the level's timeframe keeps: the open card always, as it is the one the reader can
 * act on now; a resolved card by the time it shows (when it was created or last moved); and the
 * card a link arrived at whatever its time, so the arrival always lands.
 */
function withinTimeframe(
	feedback: ReturnType<typeof feedbackCardsOf>,
	since: Date | undefined,
	arrivedAt: string | undefined,
): TimeframedFeedback {
	if (since === undefined) {
		return { ...feedback, hiddenByTime: false };
	}
	const keeps = (card: PracticeFeedbackCardEntry) =>
		card.feedbackId === arrivedAt || card.timestamp.getTime() >= since.getTime();
	const resolved = feedback.resolved.filter(keeps);
	return {
		...feedback,
		resolved,
		hiddenByTime:
			feedback.open === undefined && resolved.length === 0 && feedback.resolved.length > 0,
	};
}

/** The cards the timeframe keeps, and whether it hid every card the practice has. */
type TimeframedFeedback = ReturnType<typeof feedbackCardsOf> & { hiddenByTime: boolean };

/**
 * The Feedback tab with no card to show: "No feedback yet", or, where the timeframe hid every card,
 * that none falls in it, with a way back to all time.
 */
export function NoFeedbackShown({ onShowAllTime }: { onShowAllTime?: () => void }) {
	return (
		<EmptyState
			variant="plain"
			icon={<MessageSquareTextIcon />}
			title={onShowAllTime ? "No feedback in this timeframe" : "No feedback yet"}
			description={
				onShowAllTime
					? "Choose a longer timeframe to see earlier feedback."
					: `${CARD_GUIDANCE} Open an observation to find links to comments.`
			}
			action={
				onShowAllTime && (
					<Button variant="outline" size="sm" onClick={onShowAllTime}>
						Show all time
					</Button>
				)
			}
		/>
	);
}
