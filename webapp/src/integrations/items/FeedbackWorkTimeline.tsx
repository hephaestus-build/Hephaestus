import { Fragment, type ReactNode } from "react";

import { cn } from "cn";
import { definitionFor, statusToneClass } from "@/components/patterns/status/status-def";
import { FOCUS_RING } from "@/components/ui/focus";
import {
	Timeline,
	TimelineItem,
	TimelineMarker,
	TimelineTime,
	TimelineTitle,
} from "@/components/ui/timeline";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { ItemReference, ItemScope, isNumbered } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/sentence";
import { formatDay, formatShortDay } from "@/lib/dates";

import { OUTCOME_DEFS, type Outcome } from "@/components/practice-vocabulary/outcome-defs";
import type { TimelinePiece } from "@/integrations/items/practice-feedback-timeline";
import type { WorkObservation } from "@/integrations/items/PracticeFeedbackCard";

/**
 * The newest work is what matters, so a line wider than its box opens at its end and stays there when
 * the box or the line changes size. It does not move while the reader is away from the end or a piece
 * has focus, so what they look at stays in place.
 */
function keepNewestInView(scroller: HTMLDivElement) {
	let atEnd = true;
	const readPosition = () => {
		const offset = Math.abs(scroller.scrollLeft);
		atEnd = offset + scroller.clientWidth >= scroller.scrollWidth - 1;
		scroller.toggleAttribute("data-earlier", offset > 1);
		scroller.toggleAttribute("data-later", !atEnd);
	};
	const showEnd = () => {
		if (atEnd && !scroller.contains(document.activeElement)) {
			// A right-to-left box ends at the left, where scrollLeft counts down from zero.
			const toEnd = getComputedStyle(scroller).direction === "rtl" ? -1 : 1;
			scroller.scrollLeft = toEnd * scroller.scrollWidth;
		}
		readPosition();
	};
	showEnd();
	const resize = new ResizeObserver(showEnd);
	resize.observe(scroller);
	if (scroller.firstElementChild) {
		resize.observe(scroller.firstElementChild);
	}
	scroller.addEventListener("scroll", readPosition, { passive: true });
	return () => {
		resize.disconnect();
		scroller.removeEventListener("scroll", readPosition);
	};
}

/** What a screen reader hears for each outcome on the timeline, in the student's words. */
const OUTCOME_WORDS: Record<Outcome, string> = {
	MET: "clean",
	NOT_MET: "needed attention",
	DOES_NOT_APPLY: "did not apply",
	COULD_NOT_DETERMINE: "not decided",
};

/**
 * Half the thin line between two places on the timeline, from the edge of one to the middle of the
 * gap: green where it joins two clean pieces of the run, dashed towards the places still missing,
 * absent where the line ends. It stops short of the marker, so no marker needs a ground to cover it.
 */
type Joint = "clean" | "plain" | "missing" | "none";

/**
 * One dash pattern for the line to the places still missing, 3 px dash and 3 px gap, drawn as a
 * gradient rather than a dashed border, whose dashes the browser fits to each half on its own. The
 * two halves of a joint meet in the middle of the gap between two places: the half after a place
 * runs its pattern back from that middle starting with a gap, the half before the next place runs
 * it on from the middle starting with a dash, so across the middle the pattern goes on unbroken.
 */
const DASHES = {
	/** The half before a place: from the middle, dash first. */
	before: "bg-[repeating-linear-gradient(to_right,currentColor_0_3px,transparent_3px_6px)]",
	/** The half after a place: back from the middle, gap first. */
	after: "bg-[repeating-linear-gradient(to_left,transparent_0_3px,currentColor_3px_6px)]",
} as const;

function JointLine({ kind, side }: { kind: Joint; side: "before" | "after" }) {
	if (kind === "missing") {
		return (
			<span
				aria-hidden
				data-joint="missing"
				className={cn("h-px flex-1 text-muted-foreground/40", DASHES[side])}
			/>
		);
	}
	return (
		<span
			aria-hidden
			data-joint={kind}
			className={cn(
				"h-px flex-1",
				kind === "clean" && "bg-success",
				kind === "plain" && "bg-border",
			)}
		/>
	);
}

/** One place on the line, in an event or in a placeholder: the same width, the same stack. */
const PLACE = "flex min-w-14 flex-1 flex-col items-center gap-1 text-center";

/** The line through one place: its marker between the joints, which are drawn and never read. */
function PlaceLine({ left, right, marker }: { left: Joint; right: Joint; marker: ReactNode }) {
	return (
		<span className="flex h-4 w-full items-center gap-1.5">
			<JointLine kind={left} side="before" />
			{marker}
			<JointLine kind={right} side="after" />
		</span>
	);
}

/**
 * Older work the line leaves out: a short stretch of line led by "…" before the first piece shown,
 * with no count, since the pattern is in the newest pieces. A screen reader hears that there is
 * earlier work.
 */
function EarlierWork() {
	return (
		// A list entry that is read but is no event: it takes no tab stop and no arrow key.
		<div role="listitem" data-earlier-work="" className="flex flex-none flex-col items-center">
			<span aria-hidden className="flex h-4 w-8 items-center gap-1">
				<span className="text-xs leading-none text-muted-foreground">…</span>
				<JointLine kind="plain" side="after" />
			</span>
			<span className="sr-only">Earlier work not shown</span>
		</div>
	);
}

/**
 * The moment the feedback was created, between the evidence and the work since: a thin upright
 * tick standing on the line, with a caption under it. The line runs through it without a break,
 * solid up to the tick and in the kind of what follows after it. It takes only the room its caption
 * needs, and a screen reader hears each piece's own "before this feedback" instead.
 */
function FeedbackCreated({ right }: { right: Joint }) {
	return (
		<div
			aria-hidden
			data-feedback-created=""
			className="flex flex-none flex-col items-center gap-1 text-center"
		>
			{/* No gap and no padding on the line's row, so both halves meet the tick. */}
			<span className="flex h-4 w-full items-center">
				<JointLine kind="plain" side="before" />
				<span data-feedback-created-tick="" className="h-3 w-px shrink-0 bg-muted-foreground" />
				<JointLine kind={right} side="after" />
			</span>
			{/* One word a line, so the mark stays as narrow as a piece of work. */}
			<span className="w-min px-1 text-xs text-muted-foreground">Feedback created</span>
		</div>
	);
}

/**
 * The reviewed work behind the feedback, oldest to newest along one thin line across the width:
 * each piece the registry's icon for its outcome in its tone (a check in a circle for clean, a
 * wrench for needed attention, as the profile and the admin pages draw them), with nothing behind
 * it, evenly spaced, with its link and its day under it. A thin upright mark captioned "Feedback
 * created" parts the evidence from the work since. A clean piece before it is drawn muted, as it
 * does not count towards resolving the feedback. The clean run since the feedback is joined in
 * green, and the pieces still missing to resolve it wait as small hollow dots at the end, the last
 * one marked "resolves", so the line shows what the meter counts. It is a horizontal `Timeline`
 * with one tab stop and Left and Right between pieces (wrapped in Right to left text), and each
 * piece is named by its work and described by "28 August, needed attention"; a piece before the
 * feedback adds "before this feedback". A piece with an observation opens it from its marker,
 * "Open the observation", while its label keeps the link to the work; both stay in the Tab order. A
 * narrow screen scrolls the line inside its own box, newest in view until the reader scrolls away
 * or a piece takes focus.
 */
export function FeedbackWorkTimeline({
	pieces,
	earlier,
	missing,
	createdAt,
	onOpenObservation,
}: {
	pieces: TimelinePiece[];
	createdAt: Date;
	/** How many older pieces the line leaves out; any at all draws the "…" stretch, without the number. */
	earlier: number;
	/** The clean pieces still missing to resolve the feedback; zero once it can no longer resolve. */
	missing: number;
	onOpenObservation?: (work: WorkObservation) => void;
}) {
	const references = pieces.map(({ ref }) => ref.reference);
	const isClean = (index: number) => pieces[index]?.clean === true;
	const between = (index: number): Joint =>
		isClean(index) && isClean(index + 1) ? "clean" : "plain";
	const last = pieces.length - 1;
	// Compare recorded review times; evidence ownership alone does not establish chronology.
	const firstSince = pieces.findIndex((piece) => piece.date.getTime() >= createdAt.getTime());
	const split = firstSince === -1 ? pieces.length : firstSince;
	const hasDivider = split > 0;
	const tail: Joint = missing > 0 ? "missing" : "none";
	const before = (index: number): Joint => {
		if (index > 0) {
			return between(index - 1);
		}
		return earlier > 0 ? "plain" : "none";
	};
	const after = (index: number): Joint => {
		if (hasDivider && index === split - 1) {
			return "plain";
		}
		if (index < last) {
			return between(index);
		}
		return tail;
	};

	if (pieces.length === 0) {
		return null;
	}
	return (
		<ItemScope items={references}>
			<div
				ref={keepNewestInView}
				className="relative z-10 -mx-1 overflow-x-auto px-1 py-1 ltr:not-focus-within:data-earlier:mask-l-from-8 ltr:not-focus-within:data-later:mask-r-from-8 rtl:not-focus-within:data-earlier:mask-r-from-8 rtl:not-focus-within:data-later:mask-l-from-8"
			>
				<Timeline
					orientation="horizontal"
					loop={false}
					aria-label="Where it happened"
					className="w-max min-w-full"
				>
					{earlier > 0 && <EarlierWork />}
					{pieces.map((piece, index) => {
						// The outcome's own icon in its own tone, as the profile and the admin pages draw it. Clean
						// work before the feedback is muted: only the work since counts towards resolving it.
						const def = definitionFor(OUTCOME_DEFS, piece.outcome);
						const Icon = def.icon;
						const beforeFeedback = index < split;
						const { observationId } = piece;
						const to = piece.ref.reference;
						const name = refText(to, isNumbered(to) ? "number" : "short", undefined, references);
						const icon = (
							<Icon
								aria-hidden
								data-outcome={piece.outcome}
								data-before-feedback={beforeFeedback ? "" : undefined}
								className={cn(
									"size-4 shrink-0",
									beforeFeedback && piece.outcome === "MET"
										? "text-muted-foreground"
										: statusToneClass(def.badgeVariant),
								)}
							/>
						);
						return (
							<Fragment key={piece.key}>
								{hasDivider && index === split && <FeedbackCreated right="plain" />}
								<TimelineItem className={PLACE}>
									<PlaceLine
										left={before(index)}
										right={after(index)}
										marker={
											observationId !== undefined && onOpenObservation ? (
												// A marker is hidden from assistive technology, so the control sits beside it, not in it.
												<Tooltip>
													<TooltipTrigger
														render={
															<button
																type="button"
																data-observation-action=""
																aria-label={`Open the observation on ${name}, ${formatDay(piece.date)}`}
																onClick={() => onOpenObservation({ observationId, ref: piece.ref })}
																// The marker keeps its place on the line; the padding only widens what a press hits.
																className={cn(
																	"-m-1 shrink-0 cursor-pointer rounded-full p-1",
																	FOCUS_RING,
																)}
															/>
														}
													>
														{icon}
													</TooltipTrigger>
													<TooltipContent>Open the observation</TooltipContent>
												</Tooltip>
											) : (
												<TimelineMarker variant="icon">{icon}</TimelineMarker>
											)
										}
									/>
									<span className="flex flex-col">
										<TimelineTitle render={<span className="sr-only" />}>{name}</TimelineTitle>
										<span className="max-w-48 text-xs [&_:is(a,button)]:inline-flex [&_:is(a,button)]:min-h-6 [&_:is(a,button)]:min-w-6 [&_:is(a,button)]:items-center">
											{isNumbered(to) ? (
												<ItemReference to={to} level="number" />
											) : (
												<ItemReference to={to} level="short" />
											)}
										</span>
										<TimelineTime
											dateTime={piece.date.toISOString()}
											className="whitespace-nowrap tabular-nums"
										>
											<span aria-hidden>{formatShortDay(piece.date)}</span>
											<span className="sr-only">
												{formatDay(piece.date)}, {OUTCOME_WORDS[piece.outcome]}
												{beforeFeedback && ", before this feedback"}
											</span>
										</TimelineTime>
									</span>
								</TimelineItem>
							</Fragment>
						);
					})}
					{hasDivider && split === pieces.length && <FeedbackCreated right={tail} />}
					{Array.from({ length: missing }, (_, index) => (
						// The places the run still has to fill: drawn, not read, as the meter says it.
						<div key={`missing ${index}`} aria-hidden className={PLACE}>
							<PlaceLine
								left="missing"
								right={index < missing - 1 ? "missing" : "none"}
								marker={
									<span className="size-2.5 shrink-0 rounded-full border border-muted-foreground/50" />
								}
							/>
							{index === missing - 1 && (
								<span className="text-xs whitespace-nowrap text-muted-foreground">resolves</span>
							)}
						</div>
					))}
				</Timeline>
			</div>
		</ItemScope>
	);
}
