import { cn } from "cn";

import { HephaestusHolds } from "./Hephaestus";
import {
	LandingCard,
	LandingMessage,
	LandingNote,
	LandingNoteText,
	LandingWorkItem,
} from "./LandingCards";
import section from "./LandingSection.module.css";
import styles from "./LandingWayHomeSection.module.css";

const HOUSES = [
	{ x: 0, width: 150, height: 190, lit: [1, 6] },
	{ x: 160, width: 110, height: 260, lit: [2] },
	{ x: 280, width: 170, height: 150, lit: [4] },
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

function When({ children }: { children: string }) {
	return <p className="px-3.5 pt-3 text-xs font-semibold text-highlight">{children}</p>;
}

/** After the talk: Hephaestus carries what was before along the street, to tonight. */
export function LandingWayHomeSection() {
	return (
		<div className="dark">
			<section
				aria-labelledby="landing-memory-heading"
				className={cn(section.night, styles.home, "pt-20 sm:pt-28")}
			>
				<div className={cn(section.wrap, "grid items-start gap-12 lg:grid-cols-2 lg:gap-16")}>
					<div>
						<h2 id="landing-memory-heading" className={section.headline}>
							We can pick up where we left off.
						</h2>
						<p className="mt-6 max-w-xl text-lg leading-relaxed text-pretty text-muted-foreground sm:text-xl">
							I can look back at our conversation and your recent work in this workspace.
						</p>
					</div>
					<div className="lg:pt-6">
						<p className="mb-3 text-lg font-semibold text-highlight">Tonight</p>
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
							<LandingNoteText answer>
								<p className="text-lg leading-snug sm:text-xl">
									You turned a bug report into a story people took home.
								</p>
							</LandingNoteText>
						</LandingNote>
						<p className="mt-5 text-right text-sm text-muted-foreground">
							Example · On the way home
						</p>
					</div>
				</div>
				<div className={styles.street}>
					<Houses />
					<ol className={cn(section.wrap, styles.walk)}>
						<li className={styles.sign}>
							<LandingCard>
								<When>In March</When>
								<LandingWorkItem
									kind="issue"
									number={412}
									title="Two tickets for the last seat"
									closed
								/>
							</LandingCard>
						</li>
						<li className={styles.trail} aria-hidden="true" />
						<li className={styles.lamp}>
							<HephaestusHolds mood="glad" looks="right" lit>
								<LandingCard tilt={-2}>
									<When>Last night</When>
									<div className="px-3.5 pt-2 pb-4">
										<LandingMessage from="you">
											<p className="text-base leading-snug font-semibold">
												“We both bought the last seat. Which of us gets to sit down?”
											</p>
										</LandingMessage>
									</div>
								</LandingCard>
							</HephaestusHolds>
						</li>
					</ol>
				</div>
			</section>
		</div>
	);
}
