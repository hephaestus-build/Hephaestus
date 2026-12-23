import { cn } from "cn";
import type { ReactNode } from "react";

import type { StyleWithCustomProperties } from "./custom-properties";

import { HephaestusHolds } from "./Hephaestus";
import {
	LandingCard,
	LandingGoal,
	LandingMessage,
	LandingNote,
	LandingNoteText,
	LandingWorkItem,
} from "./LandingCards";
import styles from "./LandingScenes.module.css";

const HOUSES = [
	{ x: 0, width: 150, height: 190, lit: [1, 6] },
	{ x: 160, width: 110, height: 260, lit: [2] },
	{ x: 280, width: 170, height: 150, lit: [0, 5] },
	{ x: 640, width: 130, height: 210, lit: [3] },
	{ x: 780, width: 180, height: 140, lit: [1] },
	{ x: 1090, width: 120, height: 250, lit: [4, 7] },
	{ x: 1220, width: 180, height: 170, lit: [0] },
];

/** The street in the evening. A few windows still have light. */
function Houses() {
	return (
		<svg className={styles.houses} viewBox="0 0 1400 280" aria-hidden="true">
			{HOUSES.map(({ x, width, height, lit }) => (
				<g key={x}>
					<rect
						x={x}
						y={280 - height}
						width={width}
						height={height + 20}
						rx="14"
						fill="currentColor"
					/>
					{Array.from({ length: 8 }, (_, index) => ({
						index,
						left: x + 22 + (index % 2) * (width - 74),
						top: 280 - height + 24 + Math.floor(index / 2) * 46,
					}))
						.filter(({ top }) => top < 250)
						.map(({ index, left, top }) => (
							<rect
								key={index}
								x={left}
								y={top}
								width="30"
								height="26"
								rx="6"
								fill={lit.includes(index) ? "oklch(0.86 0.11 85)" : "oklch(0.21 0.04 264)"}
							/>
						))}
				</g>
			))}
		</svg>
	);
}

interface SignProps {
	when: string;
	/** How high the sign hangs over the street. */
	post: string;
	children: ReactNode;
}

function Sign({ when, post, children }: SignProps) {
	return (
		<li className={styles.sign} style={{ "--post": post } satisfies StyleWithCustomProperties}>
			<LandingCard>
				<p className="px-3.5 pt-3 text-xs font-semibold text-highlight">{when}</p>
				{children}
			</LandingCard>
		</li>
	);
}

/** After the talk: Hephaestus carries what was before along the street, to today. */
export function LandingWayHomeSection() {
	return (
		<div className="dark">
			<section
				aria-labelledby="landing-memory-heading"
				className={cn(styles.home, "pt-20 sm:pt-28")}
			>
				<div className={cn(styles.wrap, "grid items-start gap-12 lg:grid-cols-2 lg:gap-16")}>
					<div>
						<h2 id="landing-memory-heading" className={styles.headline}>
							We can pick up where we left off.
						</h2>
						<p className="mt-6 max-w-xl text-lg leading-relaxed text-pretty text-muted-foreground sm:text-xl">
							I can look back at our conversation and your recent work in this workspace. For now, I
							keep the goal you save in <strong className="text-foreground">Our work</strong>{" "}
							separate from my answers and reviews.
						</p>
					</div>
					<div className="lg:pt-6">
						<LandingCard tilt={-1}>
							<div className="p-5">
								<LandingMessage from="you">
									<p className="text-xl leading-snug sm:text-2xl">
										On the way home, two people were still talking about the last seat.
									</p>
								</LandingMessage>
							</div>
						</LandingCard>
						<LandingNote tilt={1}>
							<LandingNoteText>
								<LandingMessage from="hephaestus">
									<p className="text-lg leading-snug sm:text-xl">
										It all began with two open windows and your bug report,{" "}
										<span className="underline underline-offset-4">#412</span>.
									</p>
								</LandingMessage>
							</LandingNoteText>
						</LandingNote>
					</div>
				</div>
				<div className={styles.street}>
					<Houses />
					<ol className={cn(styles.wrap, styles.walk)}>
						<Sign when="In March" post="8.5rem">
							<LandingGoal />
						</Sign>
						<li className={cn(styles.lamp, "lg:mr-16 lg:ml-auto")}>
							<HephaestusHolds mood="glad" looks="right" lit>
								<LandingCard tilt={-2}>
									<p className="px-3.5 pt-3 text-xs font-semibold text-highlight">In April</p>
									<LandingWorkItem
										kind="issue"
										number={412}
										title="Two tickets for the last seat"
									/>
								</LandingCard>
							</HephaestusHolds>
						</li>
					</ol>
				</div>
			</section>
		</div>
	);
}
