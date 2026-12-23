import { cn } from "cn";
import { ClipboardCheck, Lightbulb } from "lucide-react";
import type { CSSProperties, ReactNode } from "react";

import { HephaestusLogoMark } from "@/components/brand/HephaestusLogo";
import { GitHubIcon } from "@/components/icons/brand";
import { getPullRequestStateIcon } from "@/components/icons/provider-icons";
import { pillClasses } from "@/components/practice-vocabulary/group-visuals";
import { Badge } from "@/components/ui/badge";

import styles from "./LandingScene.module.css";

type StyleWithCustomProperties = CSSProperties & Record<`--${string}`, string>;

interface TiltedProps {
	/** Degrees. The pair of a cluster leans in opposite directions. */
	tilt: number;
	children: ReactNode;
}

interface LandingClusterProps {
	/** The column at the side of the headline, where the scene has room for one. */
	side: "left" | "right";
	/** What the card is about. Hephaestus is glad about a strength. */
	about: "strength" | "goal" | "question" | "next-step";
	children: ReactNode;
}

/** The person's own card, and under it what Hephaestus says about it. */
export function LandingCluster({ side, about, children }: LandingClusterProps) {
	return (
		<li className={styles.cluster} data-side={side} data-about={about}>
			{children}
		</li>
	);
}

/** Something of the person's: a pull request, a goal, a question. */
export function LandingCard({ tilt, children }: TiltedProps) {
	return (
		<div
			className={styles.card}
			style={{ "--tilt": `${tilt}deg` } satisfies StyleWithCustomProperties}
		>
			{children}
		</div>
	);
}

/** What Hephaestus says about the card above it, in the brand's edge and with its face. */
export function LandingNote({ tilt, children }: TiltedProps) {
	return (
		<div
			className={cn(styles.card, styles.note)}
			style={{ "--tilt": `${tilt}deg` } satisfies StyleWithCustomProperties}
		>
			{children}
		</div>
	);
}

export function LandingNoteText({ children }: { children: ReactNode }) {
	return (
		<div className="flex items-start gap-2.5 p-3.5">
			<HephaestusLogoMark className="size-7" />
			<div className="min-w-0 text-sm leading-snug text-pretty text-foreground">{children}</div>
		</div>
	);
}

interface LandingPracticeProps {
	/** A practice of the shipped catalog, named as it is there. */
	name: string;
	/** The palette key of its group in the catalog. */
	color: string;
	children?: ReactNode;
}

/** The practice that a note is about, across the note's top. */
export function LandingPractice({ name, color, children }: LandingPracticeProps) {
	return (
		<p
			className={cn(
				"flex items-center gap-1.5 rounded-t-2xl px-3.5 py-2 text-xs font-medium",
				pillClasses(color),
			)}
		>
			<ClipboardCheck className="size-3.5 shrink-0" aria-hidden="true" />
			<span className="min-w-0 flex-1">{name}</span>
			{children}
		</p>
	);
}

export function LandingNextStep({ children }: { children: ReactNode }) {
	return (
		<p className="mx-3.5 mb-3.5 flex items-start gap-2 rounded-lg border border-highlight/40 bg-highlight-wash px-2.5 py-2 text-sm leading-snug text-pretty">
			<Lightbulb className="mt-0.5 size-4 shrink-0 text-highlight" aria-hidden="true" />
			<span>
				<span className="font-semibold">Next step:</span> {children}
			</span>
		</p>
	);
}

const PULL_REQUEST_STATES = {
	OPEN: { label: "Open", className: "bg-provider-open text-provider-open-foreground" },
	MERGED: { label: "Merged", className: "bg-provider-done text-provider-done-foreground" },
} as const;

interface LandingPullRequestProps {
	state: keyof typeof PULL_REQUEST_STATES;
	number: number;
	title: string;
	/** The strip of small facts that the provider prints under a change. */
	children: ReactNode;
}

export function LandingPullRequest({ state, number, title, children }: LandingPullRequestProps) {
	const { label, className } = PULL_REQUEST_STATES[state];
	const { icon: StateIcon } = getPullRequestStateIcon("GITHUB", state);
	return (
		<>
			<div className="flex flex-col gap-2 p-3.5">
				<div className="flex items-center gap-2 text-xs text-muted-foreground">
					<Badge className={className}>
						<StateIcon />
						{label}
					</Badge>
					<span className="font-mono">#{number}</span>
					<GitHubIcon className="ml-auto size-4" />
				</div>
				<p className="text-base leading-snug font-semibold text-foreground">{title}</p>
			</div>
			<div className="flex flex-wrap items-center gap-x-3 gap-y-1 border-t border-border/70 px-3.5 py-2 text-xs font-medium text-muted-foreground">
				{children}
			</div>
		</>
	);
}
