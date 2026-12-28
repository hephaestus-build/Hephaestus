import {
	ArrowRightIcon,
	CheckIcon,
	ChevronRightIcon,
	ClockIcon,
	FootprintsIcon,
	PackageIcon,
} from "lucide-react";
import { type ComponentProps, type ComponentType, type ReactNode, useId, useState } from "react";

import { cn } from "cn";
import type { ItemRef } from "@/api/types.gen";
import { InfoTip } from "@/components/patterns/content/InfoTip";
import { TipPopover } from "@/components/patterns/content/TipPopover";
import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, statusValues } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { FeedbackResponseForm } from "@/components/practice-vocabulary/FeedbackResponseForm";
import {
	type GroupMark,
	groupMark,
	pillClasses,
	UNASSIGNED_GROUP_VISUAL,
} from "@/components/practice-vocabulary/group-visuals";
import { WrittenByHephaestusNote } from "@/components/practice-vocabulary/WrittenByHephaestusNote";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import { FOCUS_RING } from "@/components/ui/focus";
import { InlineLink } from "@/components/ui/inline-link";
import { Meter, MeterSegments, MeterTrack, MeterValue } from "@/components/ui/meter";
import { PopoverTitle } from "@/components/ui/popover";
import { Skeleton } from "@/components/ui/skeleton";
import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { useNow } from "@/hooks/use-now";
import { formatDay, formatDayTime, formatShortDay } from "@/lib/dates";
import type { PanelState } from "@/lib/panel-state";
import { hasText } from "@/lib/text";

import { UNVERIFIED_HISTORY_NOTE } from "./claim-currentness";
import { REMOVE_COMMENTS_CONFIRMATION, removalChoice } from "./comment-removal";
import { COPY_TITLE, type CopySummary, copySummaryText } from "./copy-on-the-work";
import {
	FEEDBACK_RESOLUTION_DEFS,
	RESPONSE_TONE,
	type FeedbackResolution,
	type KnownFeedbackResolution,
} from "./feedback-resolution-defs";
import { FEEDBACK_STATE_DEFS, type FeedbackState, isOpenFeedback } from "./feedback-state-defs";
import { count, type FeedbackTextSegment, linkWork } from "./feedback-text";
import {
	UNKNOWN_USEFULNESS_DEF,
	FEEDBACK_USEFULNESS_DEFS,
	type FeedbackUsefulness,
} from "./feedback-usefulness-defs";
import { type WorkSeenIn, workKey, workSeenIn } from "./feedback-work-kind";
import { FeedbackPoint, type FeedbackPointData } from "./FeedbackPoint";
import { FeedbackText } from "./FeedbackText";
import { FeedbackWorkTimeline } from "./FeedbackWorkTimeline";
import type { Outcome } from "./outcome-defs";
import { cleanProgress, timelinePieces } from "./practice-feedback-timeline";
import { PracticeInGroup } from "./PracticeInGroup";

export type ResponseFormKind = "comment" | "disagreement";

/** The control whose write is in flight, so the spinner lands on it and nowhere else. */
export type ResponseControl = "rating" | "answer" | "send" | "disagree";

/**
 * An answer that resolves the feedback, the card's own way to close it beside the work coming back
 * clean. A disagreement closes the card without resolving the feedback, so it has its own Disagree
 * button.
 */
export type ResolvingAnswer = Exclude<KnownFeedbackResolution, "DISAGREE">;

/**
 * One piece of reviewed work on the card's timeline — the evidence behind the feedback — with
 * what the review saw on it.
 */
export interface ReviewedWorkOutcome {
	/** The work by number — "!425" — linked to its page when the provider has one. */
	ref: ItemRef;
	/** When the work was reviewed; the timeline orders by it and shows it as the short day, "28 Aug". */
	date: Date;
	outcome: Outcome;
	/** The observation that recorded what the review saw; an example's work has none. */
	observationId?: string;
}

/**
 * One piece of work that came back clean on the practice since the feedback was prepared. It has
 * no outcome of its own: being here is what the timeline marks it with.
 */
export interface CleanWork {
	ref: ItemRef;
	/** When the piece was reviewed; the timeline orders and dates it by this. */
	date: Date;
	/** The observation that counted it clean; an example's work has none. */
	observationId?: string;
}

/** A piece of work on the card's timeline, by the observation that recorded it. */
export interface WorkObservation {
	observationId: string;
	ref: ItemRef;
}

/** The practice's pill carries its group's icon and color, muted like the group's name without one. */
function practiceGroupMark(group?: PracticeFeedbackCardGroup): GroupMark | undefined {
	if (group === undefined) {
		return undefined;
	}
	return groupMark({
		Icon: group.icon ?? PackageIcon,
		pill: hasText(group.color) ? pillClasses(group.color) : UNASSIGNED_GROUP_VISUAL.pill,
	});
}

/** The group a card's practice belongs to, with what the card draws its name in. */
export interface PracticeFeedbackCardGroup {
	slug: string;
	name: string;
	/**
	 * The group's palette key, `PracticeGroup.color`; without one the pill and the group name are
	 * neutral grey.
	 */
	color?: string | null;
	icon?: ComponentType<{ className?: string; size?: number }>;
}

/**
 * One piece of practice feedback as the page lists it, keyed by the feedback's id: everything the
 * card shows. The handlers that open a level and the rating are bound by whoever renders it.
 */
export interface PracticeFeedbackCardEntry {
	feedbackId: string;
	unverifiedHistory?: boolean;
	practiceSlug: string;
	practiceName: string;
	/**
	 * The group the practice belongs to; a practice in none has no group here, and the card names
	 * it as unassigned with nowhere to go.
	 */
	group?: PracticeFeedbackCardGroup;
	headline: string;
	/**
	 * What was seen, in the composer's own Markdown: paragraphs, bullet lists, bold, italic and
	 * inline code. Every reference to a piece of work the card carries — its evidence and its clean
	 * work — becomes that piece's link wherever it stands in the text.
	 */
	body: string;
	/**
	 * The evidence behind the feedback; the timeline shows the newest, oldest to newest, in any
	 * order given, and marks that older ones exist with one short "…" stretch at its start.
	 */
	reviewedWork: ReviewedWorkOutcome[];
	/**
	 * The clean work since, oldest first and at most `cleanNeeded` long; each piece carries the day
	 * it was reviewed, so the timeline places it among the evidence by time rather than after it. The
	 * meter fills by it, and once resolved these are the pieces that resolved it.
	 */
	cleanWork: CleanWork[];
	cleanNeeded: number;
	nextStep: string;
	/**
	 * How the feedback resolves, or how it did: on an open card the meter's tooltip and
	 * description, on any other the sentence under "Work reviewed for this practice".
	 */
	condition: FeedbackTextSegment[];
	state: FeedbackState;
	/** When the feedback was created or, once `state` is resolved or closed, when that happened. */
	timestamp: Date;
	/** Immutable preparation time; the footer timestamp may instead describe a later closure. */
	preparedAt: Date;
	/** What the closed card says about the copy on the work; absent for a card that has no copy. */
	copySummary?: CopySummary;
}

/**
 * A card whose words the page cannot show: newer feedback replaced it before the reader answered
 * it, its practice no longer sends feedback to the page, or its evidence is gone. Its copy on the
 * work is still live, so the card keeps the work and that copy, and nothing else. It is never new.
 * The one answer that it takes is a disagreement that removes the comments.
 */
export interface CopyOnlyFeedbackCardEntry {
	kind: "copy-only";
	feedbackId: string;
	/** The work that the copy is on. */
	work: ItemRef;
	/** Immutable preparation time, which the footer states. */
	preparedAt: Date;
	copySummary: CopySummary;
}

/** Whether the card shows only its copy on the work. */
export function isCopyOnly(
	card: PracticeFeedbackCardEntry | CopyOnlyFeedbackCardEntry,
): card is CopyOnlyFeedbackCardEntry {
	return "kind" in card;
}

/** The card props that let one piece of feedback be rated and answered. */
export interface FeedbackRatingProps {
	usefulness?: FeedbackUsefulness;
	/**
	 * The reader's answer, the one standing or the one being written. Addressed and Not applicable
	 * press their button; a disagreement presses neither.
	 */
	resolution?: FeedbackResolution;
	/**
	 * The form open under the footer, at most one: a rating press opens `comment`, a press on
	 * Disagree opens `disagreement`, and saving or canceling closes the form.
	 */
	openForm?: ResponseFormKind;
	/** A response is being written, so every response control waits. */
	pending?: boolean;
	/**
	 * The control that shows the spinner, once a write has outlasted the delay that keeps a quick one
	 * silent. The caller owns it, because two cards for one piece of feedback share one write.
	 */
	pendingControl?: ResponseControl;
	/**
	 * A press on a rating button, the chosen one included: the caller decides that a second press
	 * withdraws. Without it the card has no rating buttons, as a control nobody can answer is hidden
	 * rather than disabled.
	 */
	onRate?: (usefulness: FeedbackUsefulness) => void;
	onSaveNote?: (comment: string) => void;
	onCancelResponse?: () => void;
	/** Without it the card has no Disagree button. The caller decides what a press on a standing disagreement does. */
	onDisagree?: () => void;
	/** `removeComment` is the reader's choice to take the comment off the work too. */
	onSaveDisagreement?: (comment: string, removeComment: boolean) => void;
	/**
	 * A press on Addressed or Not applicable, the chosen one included: the caller decides that a
	 * second press takes the answer back. Without it the card has none of these buttons, and neither
	 * has a card that the work resolved, or that a practice change or a disagreement closed.
	 */
	onResolve?: (answer: ResolvingAnswer) => void;
	/**
	 * Disagrees and removes the comments, after the reader confirmed it. Only a card that shows only its
	 * copy has it: without the words, there is nothing else to answer.
	 */
	onRemoveComments?: () => void;
}

/**
 * The copy on the work, closed by default. Closed, it says the line of the page's summary. Open, only
 * the copy's own read speaks, which may be newer. A card whose work got no copy has nothing to open.
 * Once the reader has opened it, the control stays also when the copy is gone, so the open section
 * does not disappear while they read it.
 */
function CopyDisclosure({ summary, children }: { summary?: CopySummary; children?: ReactNode }) {
	const [open, setOpen] = useState(false);
	const [everOpened, setEverOpened] = useState(false);
	const now = new Date(useNow());
	const lineId = useId();
	if (
		summary === undefined ||
		children === undefined ||
		(summary.copyState === "NONE" && !everOpened)
	) {
		return null;
	}
	return (
		// Above the card's link, which would take a press on this control.
		<div className="relative z-10 px-4 pb-2">
			<Collapsible
				open={open}
				onOpenChange={(next) => {
					setOpen(next);
					setEverOpened(true);
				}}
			>
				<CollapsibleTrigger
					render={
						<Button
							type="button"
							variant="ghost"
							size="sm"
							className="group -ml-2.5"
							aria-describedby={open ? undefined : lineId}
						/>
					}
				>
					<ChevronRightIcon
						aria-hidden
						className="size-4 transition-transform group-aria-expanded:rotate-90 motion-reduce:transition-none"
					/>
					{COPY_TITLE}
				</CollapsibleTrigger>
				<CollapsibleContent className="pt-2 pb-1">{children}</CollapsibleContent>
			</Collapsible>
			{!open && (
				<p id={lineId} className="pb-1 text-sm text-muted-foreground">
					{copySummaryText(summary, (date) => formatDayTime(date, now))}
				</p>
			)}
		</div>
	);
}

export interface PracticeFeedbackCardProps extends FeedbackRatingProps {
	/** A card that shows only its copy on the work draws only `onRemoveComments` of the handlers. */
	card: PracticeFeedbackCardEntry | CopyOnlyFeedbackCardEntry;
	/** Opens the practice's own words; without it, like its siblings, the button is not drawn. */
	onLearnMore?: () => void;
	onOpenPractice?: (slug: string) => void;
	onOpenGroup?: (slug: string) => void;
	/**
	 * Opens the observation behind a piece of work on the timeline. Without it, a piece links only
	 * to the work itself.
	 */
	onOpenObservation?: (work: WorkObservation) => void;
	/**
	 * The copy of this feedback on the work, under the work reviewed, behind a control that starts
	 * closed and says the card's `copySummary`. It is mounted only while open, so a copy that reads for
	 * itself reads for no closed card. The route supplies it, since only the feedback's owner sees it.
	 * A card without it or without a `copySummary` has no control, as does a withdrawn card.
	 */
	copy?: ReactNode;
	point?: FeedbackPointData;
	why?: ReactNode;
	discuss?: ReactNode;
	reviewAgain?: ReactNode;
	onUndoDisagreement?: () => void;
	className?: string;
}

interface PracticeFeedbackDisclosureProps extends Omit<PracticeFeedbackCardProps, "card"> {
	card?: never;
	disclosure: {
		id: string;
		headline: string;
		practice: string;
		workspace?: string;
		state: FeedbackState;
		open: boolean;
		onOpenChange: (open: boolean) => void;
		detail: PanelState<{ card: PracticeFeedbackCardEntry | CopyOnlyFeedbackCardEntry }>;
	};
}

const RESOLVING_ANSWERS: ResolvingAnswer[] = ["ADDRESSED", "NOT_APPLICABLE"];

const ANSWER_WORDS: Record<ResolvingAnswer, { label: string; effect: string }> = {
	ADDRESSED: {
		label: "I fixed this",
		effect: "Marks this as fixed. Hephaestus checks your next work.",
	},
	NOT_APPLICABLE: {
		label: "Does not fit my work",
		effect: "Closes this card. Later reviews of the same work skip this point.",
	},
};

const DisagreeIcon = FEEDBACK_RESOLUTION_DEFS.DISAGREE.icon;

const DISAGREE = {
	label: "Disagree",
	description: "Closes this card. Only you can see your disagreement.",
} as const;

/**
 * The rule behind the (i) beside the zone's title on an open card, with the card's own number:
 * "Resolves when three pieces of reviewed work come back clean." The meter's line above its track
 * says the same in numbers, so the rule waits until asked for.
 */
function resolveRule(cleanNeeded: number): string {
	const pieces = count(cleanNeeded, "piece of reviewed work", "pieces of reviewed work");
	return `Resolves when ${pieces} ${cleanNeeded === 1 ? "comes" : "come"} back clean.`;
}

/**
 * The footer's phrase: a piece of feedback that is still open says when it was written, to the
 * minute — "Created 9 September, 2:10 pm" — and one the work resolved says the day it happened —
 * "Resolved 9 September" — because the minute of a resolution is the review's, not the reader's.
 */
function formatTimestamp(date: Date, state: FeedbackState, today: Date): string {
	const def = FEEDBACK_STATE_DEFS[state];
	return isOpenFeedback(state)
		? `Created ${formatDayTime(date, today)}`
		: `${def.stamp ?? def.label} ${formatDay(date)}`;
}

/**
 * The card is one target that opens the practice: "Learn more about this practice" stretches its
 * press over the whole card (the stretched-link pattern), and every other control in it, the work's
 * links and the scrolling timeline sit above that layer, so they still take their own press.
 */
const ABOVE_CARD_LINK =
	"[&_:is(a,button,textarea,input,[tabindex]):not([data-card-link])]:relative [&_:is(a,button,textarea,input,[tabindex]):not([data-card-link])]:z-10";

/**
 * The state that invites the press, while the pointer is on the card or the keyboard focuses its
 * link: the focus ring around the whole card, and (see `CardTint`) a light tint.
 */
const CARD_LINK_STATE =
	"has-[[data-card-link]:focus-visible]:border-ring has-[[data-card-link]:focus-visible]:ring-3 has-[[data-card-link]:focus-visible]:ring-focus-halo";

/**
 * The card's three section headings, "Why this was raised", "Next step" and "Your last reviewed
 * work": one size, weight and colour, each one step (`gap-1`) above what it names, so they read as
 * one set.
 */
const ZONE_HEADING = "text-sm font-semibold text-foreground";

// Keep inner rules lighter than the outer edge so they do not look like the end of the card.
const CARD_EDGE = "rounded-xl border bg-background";
const INNER_RULE = "border-border/50";

function UnverifiedHistoryNotice({ unverified }: { unverified?: boolean }) {
	return unverified === true ? (
		<p className="text-xs text-muted-foreground">{UNVERIFIED_HISTORY_NOTE}</p>
	) : null;
}

/**
 * One piece of practice feedback in zones a reader takes in at a glance. The top says what it is
 * about, its explanation under "Why this was raised"; the tinted band under it, what to do next;
 * "Work reviewed for this practice", where the practice was seen on the left, and on the right how close
 * the clean work is to resolving it and the reader's own way to close it; and the footer, when it
 * was written and how the reader rates it. Thin rules separate
 * them: above and below the band, and above the footer. Students in the first interview round found
 * the earlier card dense and its parts hard to tell apart; these zones answer that. A withdrawn card
 * keeps the head and the footer only, with the notice in between. A card whose words the page
 * cannot show keeps only its work, its copy on the work and the footer.
 */
export function PracticeFeedbackCard(
	props: PracticeFeedbackCardProps | PracticeFeedbackDisclosureProps,
) {
	if ("disclosure" in props) {
		const { disclosure, ...actions } = props;
		const { detail } = disclosure;
		const state =
			disclosure.state === "new" || detail.status !== "ready" || isCopyOnly(detail.card)
				? disclosure.state
				: detail.card.state;
		return (
			<div id={disclosure.id} className={cn("overflow-hidden", CARD_EDGE, props.className)}>
				<Collapsible open={disclosure.open} onOpenChange={disclosure.onOpenChange}>
					<CollapsibleTrigger
						className={cn(
							"group flex w-full items-center gap-3 p-3.5 text-start text-sm hover:bg-muted/50",
							FOCUS_RING,
							"focus-visible:-outline-offset-2",
						)}
					>
						<ChevronRightIcon
							className="size-4 shrink-0 text-muted-foreground group-aria-expanded:rotate-90"
							aria-hidden
						/>
						<span className="min-w-0 grow">
							<span className="block font-semibold wrap-anywhere">{disclosure.headline}</span>
							<span className="mt-1 block text-xs text-muted-foreground">
								{disclosure.practice}
								{disclosure.workspace === undefined ? "" : ` · ${disclosure.workspace}`}
							</span>
						</span>
						<StatusBadge
							def={FEEDBACK_STATE_DEFS[state]}
							className={FEEDBACK_STATE_DEFS[state].className}
						/>
					</CollapsibleTrigger>
					<CollapsibleContent aria-busy={detail.status === "loading"} className="border-t">
						{detail.status === "loading" && (
							<PracticeFeedbackCardSkeleton className="rounded-none border-0" />
						)}
						{detail.status === "error" && (
							<div className="p-3.5">
								<QueryErrorAlert
									title="We could not open this feedback"
									error={detail.error}
									pending={detail.pending}
									onRetry={detail.onRetry}
								/>
							</div>
						)}
						{detail.status === "ready" && (
							<PracticeFeedbackBody {...actions} card={detail.card} insideDisclosure />
						)}
					</CollapsibleContent>
				</Collapsible>
			</div>
		);
	}
	return <PracticeFeedbackBody {...props} />;
}

function PracticeFeedbackBody(props: PracticeFeedbackCardProps & { insideDisclosure?: boolean }) {
	const { card } = props;
	return isCopyOnly(card) ? (
		<CopyOnlyCard {...props} card={card} />
	) : (
		<WordedCard {...props} card={card} />
	);
}

/** The heading of a card that shows only its copy on the work. */
const COPY_ONLY_HEADING = "This page no longer shows this feedback";

/**
 * Only the work and the copy on it: no words, evidence, next step, meter or state badge. The copy's
 * control is the same as on every other card. Its confirmation shows the copy again, whose links are
 * the only way to see what goes.
 */
function CopyOnlyCard({
	card: { work, preparedAt, copySummary },
	copy,
	pending = false,
	onRemoveComments,
	className,
	insideDisclosure = false,
}: Pick<PracticeFeedbackCardProps, "copy" | "pending" | "onRemoveComments" | "className"> & {
	card: CopyOnlyFeedbackCardEntry;
	insideDisclosure?: boolean;
}) {
	const headingId = useId();
	const [confirming, setConfirming] = useState(false);
	const shownTimestamp = `Created ${formatDayTime(preparedAt, new Date(useNow()))}`;
	return (
		<article
			aria-labelledby={headingId}
			className={cn(
				"flex flex-col overflow-hidden",
				insideDisclosure ? undefined : CARD_EDGE,
				className,
			)}
		>
			<div className="flex flex-col gap-3 p-4">
				<p className="text-sm text-muted-foreground">
					On{" "}
					<InlineLink href={work.url ?? undefined} external>
						{work.label}
					</InlineLink>
				</p>
				<h3 id={headingId} className="max-w-3xl text-lg leading-snug font-semibold">
					{COPY_ONLY_HEADING}
				</h3>
				<p className="max-w-3xl text-sm text-foreground">Only its copy on the work shows here.</p>
			</div>
			<CopyDisclosure summary={copySummary}>{copy}</CopyDisclosure>
			<div
				className={cn(
					"flex flex-wrap items-center gap-x-4 gap-y-2 border-t px-4 py-2.5 text-xs",
					INNER_RULE,
				)}
			>
				<span className="inline-flex items-center gap-1.5 text-muted-foreground">
					<ClockIcon className="size-3.5 shrink-0" aria-hidden />
					<time dateTime={preparedAt.toISOString()}>{shownTimestamp}</time>
				</span>
				{onRemoveComments && (
					<Button
						type="button"
						variant="outline"
						size="sm"
						className="ml-auto"
						pending={pending}
						onClick={() => setConfirming(true)}
					>
						<DisagreeIcon aria-hidden />
						{copySummary.copyState === "REMOVAL_ASKED" ? "Ask again to remove" : DISAGREE.label}
					</Button>
				)}
			</div>
			{onRemoveComments && (
				<ConfirmDialog
					subject={confirming ? work : null}
					title={() => REMOVE_COMMENTS_CONFIRMATION.title}
					description={REMOVE_COMMENTS_CONFIRMATION.description}
					details={() => <div>{copy}</div>}
					confirmLabel={REMOVE_COMMENTS_CONFIRMATION.confirmLabel}
					onConfirm={onRemoveComments}
					onClose={() => setConfirming(false)}
				/>
			)}
		</article>
	);
}

function WordedCard({
	card: {
		practiceSlug,
		practiceName,
		group,
		headline,
		body,
		reviewedWork,
		cleanWork,
		cleanNeeded,
		nextStep,
		condition,
		state,
		timestamp,
		preparedAt,
		unverifiedHistory,
		copySummary,
	},
	usefulness,
	resolution,
	openForm,
	pending = false,
	pendingControl,
	onRate,
	onSaveNote,
	onCancelResponse,
	onDisagree,
	onSaveDisagreement,
	onResolve,
	onLearnMore,
	onOpenPractice,
	onOpenGroup,
	onOpenObservation,
	copy,
	point,
	why,
	discuss,
	reviewAgain,
	onUndoDisagreement,
	className,
	insideDisclosure = false,
}: PracticeFeedbackCardProps & { card: PracticeFeedbackCardEntry; insideDisclosure?: boolean }) {
	const headingId = useId();
	const responseId = useId();
	const shownTimestamp = formatTimestamp(timestamp, state, new Date(useNow()));
	const resolved = state === "resolved";
	const closed = state === "closed";
	const open = isOpenFeedback(state);
	const answerable = open || state === "marked";
	const showsAnswers = onResolve !== undefined && answerable;
	const edge = insideDisclosure ? undefined : CARD_EDGE;
	const GroupIcon = group?.icon ?? PackageIcon;
	const groupPill = hasText(group?.color) ? pillClasses(group.color) : undefined;
	const cleanCount = cleanWork.length;
	const knownWork = [...reviewedWork.map((piece) => piece.ref), ...cleanWork.map((c) => c.ref)];
	// The timeline shows the newest pieces only, oldest to newest, at most `TIMELINE_WORK_LIMIT`
	// whatever the history; what falls out of it is one "…" stretch at its start, which needs no
	// count: the pattern is in the newest pieces.
	const shown = timelinePieces(reviewedWork, cleanWork);
	const earlier = reviewedWork.length + cleanWork.length - shown.length;
	const cleanKeys = new Set(cleanWork.map((piece) => `${workKey(piece.ref)} clean`));
	const missing = resolved || closed ? 0 : Math.max(cleanNeeded - cleanCount, 0);
	// The kind and number of the work it was seen on, from the work itself; a withdrawn card says
	// nothing about the work.
	const seenIn =
		state === "withdrawn" ? undefined : workSeenIn(reviewedWork.map((piece) => piece.ref));
	// What the feedback is about: the practice, its group, the work it was seen on, and where the
	// feedback stands.
	const head = (
		<div className="flex flex-wrap items-center justify-between gap-x-4 gap-y-2">
			<PracticeInGroup
				practiceName={practiceName}
				practiceGroup={practiceGroupMark(group)}
				onOpenPractice={onOpenPractice && (() => onOpenPractice(practiceSlug))}
				groupName={group?.name ?? "Unassigned"}
				groupIcon={GroupIcon}
				groupPill={groupPill}
				onOpenGroup={group && onOpenGroup && (() => onOpenGroup(group.slug))}
			/>
			<span className="ml-auto inline-flex flex-wrap items-center gap-2">
				{seenIn && (
					// The count stays short in the head at any number of works; a hover, press or tap names
					// them, linked as the timeline below links them.
					<TipPopover
						align="end"
						trigger={
							<button
								type="button"
								// The words first, then the card's headline: a page of cards has one name per chip.
								aria-label={`${seenIn.label}: ${headline}`}
								data-work-seen-in=""
								className={cn(
									"inline-flex cursor-help items-center gap-1.5 rounded-full border px-2 py-0.5 text-xs text-muted-foreground hover:text-foreground data-open:text-foreground",
									FOCUS_RING,
								)}
							/>
						}
						content={
							<>
								<PopoverTitle className="sr-only">{seenIn.label}</PopoverTitle>
								<RecurringWorks seenIn={seenIn} reviewedWork={reviewedWork} />
							</>
						}
					>
						<seenIn.icon className="size-3.5 shrink-0" aria-hidden />
						{seenIn.label}
					</TipPopover>
				)}
				<StatusBadge
					def={FEEDBACK_STATE_DEFS[state]}
					className={FEEDBACK_STATE_DEFS[state].className}
					hidden={insideDisclosure}
				/>
			</span>
		</div>
	);

	if (state === "withdrawn") {
		// What it said was taken back as wrong, so none of it is shown: not its words, its evidence, a
		// next step, a meter that could read as progress, or buttons to answer it.
		return (
			<article
				aria-labelledby={headingId}
				className={cn("flex flex-col overflow-hidden", edge, className)}
			>
				<div className="flex flex-col gap-3 p-4">
					{head}
					<h3 id={headingId} className="max-w-3xl text-lg leading-snug font-semibold">
						This feedback was withdrawn
					</h3>
					<p className="max-w-3xl text-sm text-foreground">
						A workspace admin took it back because what it said was wrong. It says nothing about how
						your work stands on this practice.
					</p>
				</div>
				<div
					className={cn(
						"flex flex-wrap items-center gap-x-4 gap-y-2 border-t px-4 py-2.5 text-xs",
						INNER_RULE,
					)}
				>
					<span className="inline-flex items-center gap-1.5 text-muted-foreground">
						<ClockIcon className="size-3.5 shrink-0" aria-hidden />
						<time dateTime={timestamp.toISOString()}>{shownTimestamp}</time>
					</span>
				</div>
			</article>
		);
	}

	return (
		<article
			aria-labelledby={headingId}
			className={cn(
				"group/card group/link relative isolate flex flex-col overflow-hidden",
				edge,
				onLearnMore && ["cursor-pointer", ABOVE_CARD_LINK, CARD_LINK_STATE],
				state === "new" && "border-brand/45",
				resolved && "border-success/35",
				className,
			)}
		>
			{onLearnMore && <CardTint />}
			{/* What it is about. */}
			<div className="flex flex-col gap-3 p-4">
				{head}
				<h3
					id={headingId}
					className={cn("max-w-3xl text-lg leading-snug font-semibold", point && "sr-only")}
				>
					{headline}
				</h3>
				<UnverifiedHistoryNotice unverified={unverifiedHistory} />
				{/*
				 * The whole explanation under a heading that names it: it is short, and a clamp only hid the
				 * reason behind a click.
				 */}
				<CardExplanation point={point} body={body} knownWork={knownWork} />
				{onLearnMore && (
					// Muted at rest; while the card is hovered or this link focused it is a link as the app draws
					// one everywhere (`InlineLink`): in the accent and underlined, one pixel thick at the
					// same offset. On a screen without hover it is in the accent from the start, as nothing
					// would turn it.
					<InlineLink
						onClick={onLearnMore}
						data-card-link=""
						tone="action"
						size="sm"
						className="group/card-link self-end after:absolute after:inset-0"
					>
						Learn more about this practice
						<ArrowRightIcon
							aria-hidden
							className="size-3.5 shrink-0 transition-transform group-hover/card:translate-x-0.5 group-focus-visible/card-link:translate-x-0.5"
						/>
					</InlineLink>
				)}
			</div>

			{point === undefined && <NextStepBand tone={nextStepTone(state)} nextStep={nextStep} />}

			<CardLinks
				why={why}
				discuss={discuss}
				reviewAgain={reviewAgain}
				pending={pending}
				onUndoDisagreement={onUndoDisagreement}
			/>

			{/*
			 * Work reviewed for this practice: on the left, where the practice was seen, along the timeline; on the
			 * right, one compact block for the status and the action: how close the clean work is to
			 * resolving it, then the reader's own way to close it, left-aligned inside the block and the
			 * block set to the right. A narrow card stacks the block under the timeline, full width.
			 */}
			<div className="@container/progress p-4">
				<div className="grid gap-x-10 gap-y-4 @xl/progress:grid-cols-[minmax(0,1fr)_auto]">
					<div className="flex min-w-0 flex-col gap-2.5">
						<div className="flex flex-col gap-1">
							{/* The rule behind an (i) on an open card; once it no longer holds, the closing sentence in sight. */}
							<div className="flex items-center gap-1">
								<h4 className={ZONE_HEADING}>Work reviewed for this practice</h4>
								{open && (
									// One (i) per card on a page of cards: the headline tells the buttons apart.
									<InfoTip label="How this feedback resolves" nameContext={headline}>
										<p data-progress-rule="">{resolveRule(cleanNeeded)}</p>
									</InfoTip>
								)}
							</div>
							{!open && (
								<p data-progress-rule="" className="text-xs text-muted-foreground">
									<FeedbackText segments={condition} onOpenPractice={onOpenPractice} />
								</p>
							)}
						</div>
						<FeedbackWorkTimeline
							pieces={shown}
							createdAt={preparedAt}
							cleanKeys={cleanKeys}
							earlier={earlier}
							missing={missing}
							onOpenObservation={onOpenObservation}
						/>
					</div>
					{(!closed || showsAnswers) && (
						// One compact block: the meter with its count on one line, then the reader's own way to
						// close the card. Its left edges align; on a wide card it stands right of the timeline,
						// as wide as its answers, and on a narrow one it takes the full width under it.
						<div
							data-progress-status=""
							className="flex w-full flex-col gap-3 @xl/progress:w-max @xl/progress:min-w-56 @xl/progress:self-start @xl/progress:justify-self-end"
						>
							{!closed && (
								<CleanMeter
									cleanCount={cleanCount}
									cleanNeeded={cleanNeeded}
									label={cleanProgress({ cleanCount, cleanNeeded })}
									description={open ? <FeedbackText segments={condition} /> : undefined}
								/>
							)}
							{showsAnswers && (
								<div className="flex flex-col gap-1.5">
									<span id={responseId} className="text-xs text-muted-foreground">
										Or mark it yourself
									</span>
									<ToggleGroup
										aria-labelledby={responseId}
										className="flex-wrap"
										spacing={2}
										value={resolution === undefined ? [] : [resolution]}
										pending={pending}
										// An answer saves at once, so it is the person's to give, not a page tool's.
										data-agent-confirm="Saves your answer to this feedback."
									>
										{RESOLVING_ANSWERS.map((value) => {
											const { label, effect } = ANSWER_WORDS[value];
											const pressed = resolution === value;
											return (
												<FeedbackAction
													key={value}
													value={value}
													label={label}
													description={pressed ? `${effect} Select again to undo.` : effect}
													pending={pressed && pendingControl === "answer"}
													onPress={() => onResolve(value)}
												/>
											);
										})}
									</ToggleGroup>
								</div>
							)}
						</div>
					)}
				</div>
			</div>

			<CopyDisclosure summary={copySummary}>{copy}</CopyDisclosure>

			{/* When it was written, and how the reader rates it. */}
			<div
				className={cn(
					"flex flex-wrap items-center justify-between gap-x-4 gap-y-2 border-t px-4 py-2.5 text-xs",
					INNER_RULE,
				)}
			>
				<div className="flex min-w-0 flex-wrap items-center gap-x-4 gap-y-1.5">
					<span className="inline-flex items-center gap-1.5 text-muted-foreground">
						<ClockIcon className="size-3.5 shrink-0" aria-hidden />
						<time dateTime={timestamp.toISOString()}>{shownTimestamp}</time>
					</span>
				</div>
				{(onRate !== undefined || onDisagree !== undefined) && (
					<ToggleGroup
						aria-label="Rate this feedback"
						className="ml-auto"
						spacing={0.5}
						// A rating and a disagreement can stand together; the caller keeps one rating at a time.
						multiple
						value={[usefulness, resolution === "DISAGREE" ? resolution : undefined].filter(
							(value) => value !== undefined,
						)}
						pending={pending}
						// A rating saves at once, so it is the person's to give, not a page tool's.
						data-agent-confirm="Saves your rating of this feedback."
					>
						{onRate &&
							statusValues(FEEDBACK_USEFULNESS_DEFS).map((value) => {
								const def = FEEDBACK_USEFULNESS_DEFS[value];
								return (
									<FeedbackAction
										iconOnly
										key={value}
										value={value}
										label={def.label}
										description={def.description}
										pending={usefulness === value && pendingControl === "rating"}
										onPress={() => onRate(value)}
									/>
								);
							})}
						{onDisagree && (
							<FeedbackAction
								value="DISAGREE"
								label={DISAGREE.label}
								description={DISAGREE.description}
								pending={pendingControl === "disagree"}
								// Disagree stays unpressed until the reader saves the disagreement.
								onPress={onDisagree}
							/>
						)}
					</ToggleGroup>
				)}
			</div>

			<CardResponseForms
				{...{
					usefulness,
					openForm,
					pending,
					pendingControl,
					copySummary,
					onSaveDisagreement,
					onSaveNote,
					onCancelResponse,
				}}
			/>
		</article>
	);
}

function CardExplanation({
	point,
	body,
	knownWork,
}: {
	point?: FeedbackPointData;
	body: string;
	knownWork: ItemRef[];
}) {
	return (
		<div className="flex flex-col gap-1">
			{point === undefined ? (
				<>
					<h4 className={ZONE_HEADING}>Why this was raised</h4>
					<div className={cn(UNTRUSTED_MARKDOWN_PROSE, "max-w-3xl text-sm text-foreground")}>
						<UntrustedMarkdown
							renderText={(value) => <FeedbackText segments={linkWork(value, knownWork)} />}
						>
							{body}
						</UntrustedMarkdown>
					</div>
				</>
			) : (
				<FeedbackPoint point={point} showHeadline={false} />
			)}
			<WrittenByHephaestusNote />
		</div>
	);
}

function CardLinks({
	why,
	discuss,
	reviewAgain,
	pending,
	onUndoDisagreement,
}: Pick<
	PracticeFeedbackCardProps,
	"why" | "discuss" | "reviewAgain" | "pending" | "onUndoDisagreement"
>) {
	if (
		[why, discuss, reviewAgain, onUndoDisagreement].every(
			(action) => action == null || action === false,
		)
	) {
		return null;
	}
	return (
		<div className="flex flex-wrap items-center gap-2 px-4">
			{why}
			{discuss}
			{reviewAgain}
			{onUndoDisagreement && (
				<Button
					type="button"
					size="sm"
					variant="ghost"
					pending={pending}
					onClick={onUndoDisagreement}
				>
					Undo disagreement
				</Button>
			)}
		</div>
	);
}

function CardResponseForms({
	usefulness,
	openForm,
	pending,
	pendingControl,
	copySummary,
	onSaveDisagreement,
	onSaveNote,
	onCancelResponse,
}: Pick<
	FeedbackRatingProps,
	| "usefulness"
	| "openForm"
	| "pending"
	| "pendingControl"
	| "onSaveDisagreement"
	| "onSaveNote"
	| "onCancelResponse"
> & { copySummary?: CopySummary }) {
	return (
		<div className="relative z-10 flex flex-col">
			{openForm === "disagreement" && (
				<FeedbackResponseForm
					key="disagreement"
					name="Why you disagree"
					label="Why do you disagree?"
					submitLabel="Save disagreement"
					placeholder="Private note (optional)"
					removal={removalChoice(copySummary)}
					disabled={pending}
					pending={pendingControl === "send"}
					onSave={onSaveDisagreement}
					onCancel={onCancelResponse}
				/>
			)}
			{openForm === "comment" && usefulness !== undefined && (
				<FeedbackResponseForm
					key={usefulness}
					submitLabel="Save note"
					{...definitionFor(FEEDBACK_USEFULNESS_DEFS, usefulness, UNKNOWN_USEFULNESS_DEF).note}
					disabled={pending}
					pending={pendingControl === "send"}
					onSave={(comment) => onSaveNote?.(comment)}
					onCancel={onCancelResponse}
				/>
			)}
		</div>
	);
}

/**
 * What to do. On open feedback it is the card's call to action: one sheet of warm paper inside the
 * card, so no rule has to part it from the zones around it. The band stays unpositioned under the
 * card's link. Once the work resolved the feedback, the band wears the success wash and leads with the
 * green tick. Feedback the reader marked, or that closed unresolved, keeps the neutral ground
 * (`webapp/DESIGN.md` § Practice surfaces palette).
 */
type NextStepTone = "open" | "resolved" | "closed";

function nextStepTone(state: FeedbackState): NextStepTone {
	if (state === "resolved") {
		return "resolved";
	}
	return isOpenFeedback(state) ? "open" : "closed";
}

function NextStepBand({ tone, nextStep }: { tone: NextStepTone; nextStep: string }) {
	return (
		<div
			data-next-step={tone}
			className={cn(
				"mx-4 grid grid-cols-[auto_minmax(0,1fr)] items-start gap-x-3 rounded-lg border border-transparent px-4 py-3",
				tone === "open" && "bg-highlight-wash",
				tone === "resolved" && "bg-success-wash",
				tone === "closed" && "bg-sidebar",
			)}
		>
			<span className="flex h-5 items-center" aria-hidden>
				{tone === "resolved" ? (
					<span className="inline-flex size-4 items-center justify-center rounded-full bg-success">
						<CheckIcon className="size-3 text-success-foreground" strokeWidth={3} />
					</span>
				) : (
					// Footprints: the steps to take next, not the card's state, which its badge says.
					<FootprintsIcon
						className={cn("size-4", tone === "open" ? "text-highlight" : "text-muted-foreground")}
					/>
				)}
			</span>
			<div className="flex min-w-0 flex-col gap-1">
				{/* The heading stays in the set's own colour; the wash and the icon carry the accent. */}
				<h4 className={ZONE_HEADING}>Next step</h4>
				<div className={cn(UNTRUSTED_MARKDOWN_PROSE, "max-w-3xl text-sm text-foreground")}>
					<UntrustedMarkdown>{nextStep}</UntrustedMarkdown>
				</div>
			</div>
		</div>
	);
}

/** The card's zones while the feedback loads. */
export function PracticeFeedbackCardSkeleton({ className }: { className?: string } = {}) {
	return (
		<div aria-hidden className={cn("flex flex-col overflow-hidden", CARD_EDGE, className)}>
			<div className="flex flex-col gap-3 p-4">
				<div className="flex flex-wrap items-center justify-between gap-4">
					<div className="flex items-center gap-3">
						<Skeleton className="h-5 w-48 rounded-full" />
						<Skeleton className="h-5 w-36 rounded-full" />
					</div>
					<Skeleton className="h-5 w-16 rounded-full" />
				</div>
				<Skeleton className="h-7 w-full max-w-md" />
				<div className="flex flex-col gap-1">
					<Skeleton className="h-5 w-32" />
					<Skeleton className="h-5 w-full max-w-3xl" />
					<Skeleton className="h-5 w-3/5" />
				</div>
				<Skeleton className="h-5 w-52 self-end" />
			</div>
			<div className="mx-4 flex flex-col gap-1 rounded-lg border border-transparent bg-sidebar px-4 py-3 pl-11">
				<Skeleton className="h-5 w-20" />
				<Skeleton className="h-5 w-full max-w-xl" />
			</div>
			<div className="grid gap-x-10 gap-y-4 p-4 sm:grid-cols-[minmax(0,1fr)_auto]">
				<div className="flex flex-col gap-2.5">
					<Skeleton className="h-5 w-44" />
					<Skeleton className="h-4 w-64 max-w-full" />
					<Skeleton className="h-10 w-full" />
				</div>
				<div className="flex flex-col gap-3 sm:w-56">
					<Skeleton className="h-6 w-full" />
					<Skeleton className="h-8 w-full" />
				</div>
			</div>
			<div
				className={cn(
					"flex flex-wrap items-center justify-between gap-4 border-t px-4 py-2.5",
					INNER_RULE,
				)}
			>
				<Skeleton className="h-5 w-48" />
				<Skeleton className="h-8 w-28" />
			</div>
		</div>
	);
}

/**
 * The clean work in a row: one muted line in words above a segment bar that takes the block's
 * width, set like "Or mark it yourself" above the answers, so the block reads as label and control
 * twice. On an open card its tooltip carries
 * the sentence on how the feedback resolves, which stays the meter's description for a screen
 * reader; the meter then takes focus, so a keyboard opens the tooltip too.
 */
function CleanMeter({
	cleanCount,
	cleanNeeded,
	label,
	description,
}: {
	cleanCount: number;
	cleanNeeded: number;
	label: string;
	description?: ReactNode;
}) {
	const descriptionId = useId();
	const root = {
		value: cleanCount,
		max: cleanNeeded,
		"aria-label": "Clean work in a row",
		"aria-describedby": description === undefined ? undefined : descriptionId,
		getValueLabel: () => label,
		size: "sm",
		tone: "success",
		className: "w-full",
	} satisfies ComponentProps<typeof Meter>;
	const parts = (
		<>
			<MeterValue>{label}</MeterValue>
			<MeterTrack className="min-w-24">
				<MeterSegments />
			</MeterTrack>
		</>
	);
	if (description === undefined) {
		return <Meter {...root}>{parts}</Meter>;
	}
	return (
		<>
			<Tooltip>
				<TooltipTrigger render={<Meter {...root} tabIndex={0} />}>{parts}</TooltipTrigger>
				<TooltipContent className="max-w-xs">{description}</TooltipContent>
			</Tooltip>
			<span id={descriptionId} className="sr-only">
				{description}
			</span>
		</>
	);
}

const RESPONSES = { ...FEEDBACK_RESOLUTION_DEFS, ...FEEDBACK_USEFULNESS_DEFS };

function FeedbackAction({
	value,
	label,
	description,
	iconOnly = false,
	pending,
	onPress,
}: {
	value: keyof typeof RESPONSES;
	label: string;
	description: string;
	iconOnly?: boolean;
	pending: boolean;
	onPress: () => void;
}) {
	const descriptionId = useId();
	const { icon: Icon, badgeVariant } = RESPONSES[value];
	return (
		<>
			<Tooltip>
				<TooltipTrigger
					render={
						<ToggleGroupItem
							variant={iconOnly ? "quiet" : "button"}
							size={iconOnly ? "icon-sm" : "default"}
							value={value}
							pressedTone={RESPONSE_TONE[badgeVariant]}
							pending={pending}
							aria-label={iconOnly ? label : undefined}
							aria-describedby={descriptionId}
							onPressedChange={onPress}
						/>
					}
				>
					<Icon aria-hidden />
					{!iconOnly && label}
				</TooltipTrigger>
				<TooltipContent className="max-w-xs">
					{iconOnly && <span className="font-semibold">{label} · </span>}
					{description}
				</TooltipContent>
			</Tooltip>
			<span id={descriptionId} className="sr-only">
				{description}
			</span>
		</>
	);
}

/**
 * The hover and focus tint: a layer under the card's content and over its ground. The card isolates
 * its stacking, so the layer stays between the two and never takes a press.
 */
function CardTint() {
	return (
		<span
			aria-hidden
			data-card-tint=""
			className="pointer-events-none absolute inset-0 -z-10 bg-muted/0 transition-colors group-hover/card:bg-muted/25 group-has-[[data-card-link]:focus-visible]/card:bg-muted/25"
		/>
	);
}

/**
 * The works a pattern recurs in, as the chip's panel lists them: a short heading, then one line per
 * work, newest first, its number linked to the work, its title and repository muted after it, and
 * the day it was reviewed.
 */
function RecurringWorks({
	seenIn,
	reviewedWork,
}: {
	seenIn: WorkSeenIn<ItemRef>;
	reviewedWork: ReviewedWorkOutcome[];
}) {
	const lastSeen = (ref: ItemRef) =>
		Math.max(
			...reviewedWork
				.filter((piece) => workKey(piece.ref) === workKey(ref))
				.map((piece) => piece.date.getTime()),
		);
	const works = [...seenIn.pieces].sort((a, b) => lastSeen(b) - lastSeen(a));
	return (
		<div className="flex min-w-0 flex-col gap-1.5">
			<p className="font-semibold text-foreground">Recurring in {seenIn.these}</p>
			<ul className="flex min-w-0 flex-col divide-y divide-border/60 text-sm">
				{works.map((ref) => {
					const seen = lastSeen(ref);
					return (
						<li key={workKey(ref)} className="flex min-w-0 items-baseline gap-2 py-1.5">
							<InlineLink
								href={ref.url ?? undefined}
								external
								className="shrink-0 whitespace-nowrap"
							>
								{ref.label}
							</InlineLink>
							<span className="min-w-0 flex-1 truncate text-muted-foreground">
								{[ref.title, ref.container].filter(hasText).join(" · ")}
							</span>
							{Number.isFinite(seen) && (
								<time
									dateTime={new Date(seen).toISOString()}
									className="shrink-0 text-xs text-muted-foreground tabular-nums"
								>
									{formatShortDay(new Date(seen))}
								</time>
							)}
						</li>
					);
				})}
			</ul>
		</div>
	);
}
