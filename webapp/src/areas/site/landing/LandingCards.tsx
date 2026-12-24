import { cn } from "cn";
import { CircleCheck, ClipboardCheck, Lightbulb, MessageSquareQuote, Target } from "lucide-react";
import type { ReactNode } from "react";

import { HephaestusLogoMark } from "@/components/brand/HephaestusLogo";
import { GitHubIcon } from "@/components/icons/brand";
import { getIssueStateIcon, getPullRequestStateIcon } from "@/components/icons/provider-icons";
import { pillClasses } from "@/components/practice-vocabulary/group-visuals";
import { STANDING_LABEL } from "@/components/practice-vocabulary/standing-words";
import { Badge } from "@/components/ui/badge";

import type { StyleWithCustomProperties } from "./custom-properties";
import styles from "./LandingCards.module.css";

interface TiltedProps {
	/** Degrees. A card and its note lean in opposite directions. */
	tilt?: number;
	className?: string;
	children: ReactNode;
}

/** Something of the person's: an issue, a goal, a question. */
export function LandingCard({ tilt = 0, className, children }: TiltedProps) {
	return (
		<div
			className={cn(styles.card, className)}
			style={{ "--tilt": `${tilt}deg` } satisfies StyleWithCustomProperties}
		>
			{children}
		</div>
	);
}

/** What Hephaestus says about the card above it, in the brand's edge and with its face. */
export function LandingNote({
	tilt = 0,
	side = "left",
	className,
	children,
}: TiltedProps & { side?: "left" | "right" }) {
	return (
		<div
			className={cn(styles.card, styles.note, className)}
			data-side={side}
			style={{ "--tilt": `${tilt}deg` } satisfies StyleWithCustomProperties}
		>
			{children}
		</div>
	);
}

interface LandingBubbleProps {
	/** Where the one who speaks is. */
	tail: "left" | "down";
	/** Said to a screen reader, which does not see the figure. */
	speaker: string;
	className?: string;
	children: ReactNode;
}

export function LandingBubble({ tail, speaker, className, children }: LandingBubbleProps) {
	return (
		<div className={cn(styles.bubble, className)} data-tail={tail}>
			<p className="sr-only">{speaker}</p>
			{children}
		</div>
	);
}

interface LandingNoteTextProps {
	/** An answer in a conversation: the line that names the speaker is visible, as in the app. */
	answer?: boolean;
	children: ReactNode;
}

export function LandingNoteText({ answer = false, children }: LandingNoteTextProps) {
	return (
		<div className="flex items-start gap-2.5 p-3.5">
			<HephaestusLogoMark className="size-7" />
			<div className="min-w-0 text-sm leading-snug text-pretty text-foreground">
				{answer ? (
					<LandingMessage from="hephaestus">{children}</LandingMessage>
				) : (
					<>
						<p className="sr-only">Hephaestus says:</p>
						{children}
					</>
				)}
			</div>
		</div>
	);
}

interface LandingPracticeProps {
	/** A practice of the shipped catalog, named as it is there. */
	name: string;
	/** The palette key of its group in the catalog. */
	color: string;
}

/** The practice that a note is about, across the note's top. */
export function LandingPractice({ name, color }: LandingPracticeProps) {
	return (
		<p
			className={cn(
				"flex items-center gap-1.5 rounded-t-2xl px-3.5 py-2 text-xs font-medium",
				pillClasses(color),
			)}
		>
			<ClipboardCheck className="size-3.5 shrink-0" aria-hidden="true" />
			<span className="min-w-0 flex-1 text-balance">{name}</span>
		</p>
	);
}

export function LandingGoingWell() {
	return (
		<Badge variant="success">
			<CircleCheck />
			{STANDING_LABEL.STRENGTH}
		</Badge>
	);
}

export function LandingNextStep({ children }: { children: ReactNode }) {
	return (
		<p className="mx-3.5 mb-3.5 flex items-start gap-2 rounded-lg border border-highlight/40 bg-highlight-wash px-2.5 py-2 text-sm leading-snug text-pretty">
			<Lightbulb className="mt-0.5 size-4 shrink-0 text-highlight" aria-hidden="true" />
			<span>
				<span className="font-semibold">Next step</span>
				<br />
				{children}
			</span>
		</p>
	);
}

/** A goal in the person's own words, as the page Our work keeps it. */
export function LandingGoal() {
	return (
		<div className="flex flex-col gap-2 p-3.5">
			<p className="flex items-center gap-1.5 text-xs text-muted-foreground">
				<Target className="size-3.5" aria-hidden="true" />
				Our work
			</p>
			<p className="text-sm font-medium">What do you want to get better at?</p>
			<p className="text-lg leading-snug font-semibold text-balance">
				Telling stories people remember on the way home.
			</p>
		</div>
	);
}

interface LandingMessageProps {
	from: "you" | "hephaestus";
	children: ReactNode;
}

/** One message of a conversation, with the line that says who wrote it. */
export function LandingMessage({ from, children }: LandingMessageProps) {
	return (
		<>
			<p className="mb-1 flex items-center gap-1.5 text-xs text-muted-foreground">
				<span className="font-semibold text-foreground">
					{from === "you" ? "You" : "Hephaestus"}
				</span>
				{from === "hephaestus" && <Badge variant="muted">AI</Badge>}
			</p>
			{children}
		</>
	);
}

interface LandingWorkItemProps {
	kind: "issue" | "pull request";
	number: number;
	title: string;
	/** The work is finished: the issue is closed. */
	closed?: boolean;
	children?: ReactNode;
}

/** An issue or pull request, as GitHub heads it. */
export function LandingWorkItem({
	kind,
	number,
	title,
	closed = false,
	children,
}: LandingWorkItemProps) {
	const state = closed ? "CLOSED" : "OPEN";
	const { icon: StateIcon, colorClass } =
		kind === "issue"
			? getIssueStateIcon("GITHUB", state)
			: getPullRequestStateIcon("GITHUB", state);
	return (
		<div className="flex flex-col gap-2 p-3.5">
			<div className="flex items-center gap-2 text-xs text-muted-foreground">
				<Badge variant={closed ? "outline" : "success"}>
					<StateIcon className={closed ? colorClass : undefined} />
					{closed ? "Closed" : "Open"}
				</Badge>
				<span className="font-mono">#{number}</span>
				<GitHubIcon className="ml-auto size-4" />
			</div>
			<p className="text-base leading-snug font-semibold text-foreground">{title}</p>
			{children}
		</div>
	);
}

/** What the person wrote on a teammate's change. */
export function LandingReview({ number, children }: { number: number; children: ReactNode }) {
	return (
		<div className="flex flex-col gap-2 p-3.5">
			<div className="flex items-center gap-1.5 text-xs text-muted-foreground">
				<MessageSquareQuote className="size-3.5" aria-hidden="true" />
				Your review
				<span className="font-mono">#{number}</span>
				<GitHubIcon className="ml-auto size-4" />
			</div>
			<p className="text-base leading-snug text-pretty text-foreground">{children}</p>
		</div>
	);
}
