import { cn } from "cn";

import { Hephaestus, HephaestusHand } from "./Hephaestus";
import { LandingBubble } from "./LandingCards";
import { LandingSeat, LandingSeatRow } from "./LandingSeat";
import styles from "./LandingNextSection.module.css";
import section from "./LandingSection.module.css";

/** The microphone on the stage, seen from behind it: the place of the one who speaks first today. */
function Microphone() {
	return (
		<svg className={styles.microphone} viewBox="0 0 120 300" aria-hidden="true">
			<path d="M60 128v160" />
			<path d="M22 292c0-10 17-14 38-14s38 4 38 14z" />
			<path d="M26 66c0 34 14 52 34 52s34-18 34-52" />
			<rect x="38" y="8" width="44" height="86" rx="22" />
			<path d="M40 40h40M40 58h40" />
		</svg>
	);
}

/** Years later: the seat in the front row is the reader's, and Hephaestus has moved one seat on. */
export function LandingNextSection() {
	return (
		<section aria-labelledby="landing-next-heading" className={cn(styles.next, "pt-20 sm:pt-28")}>
			<div className={cn(section.wrap, "grid items-end gap-6 lg:grid-cols-2 lg:gap-16")}>
				<div>
					<p className="mb-4 text-lg font-semibold text-highlight">Where I’m headed</p>
					<h2 id="landing-next-heading" className={cn(section.headline, "lg:-mr-16")}>
						Imagine you’re the mentor.
					</h2>
				</div>
				<p className="max-w-xl text-lg leading-relaxed text-pretty text-muted-foreground sm:text-xl">
					You could choose a day for me to ask how your first talk went. Years later, you might take
					my seat in the front row as a teammate practices for their first talk.
				</p>
			</div>
			<div className={styles.turn}>
				<LandingSeatRow className={styles.turnSeats}>
					<LandingSeat />
					<LandingSeat />
					<LandingSeat />
					<span className={styles.asks}>
						<div className={styles.question}>
							<LandingBubble tail="down" speaker="You, years later:">
								<p className="text-2xl leading-tight font-bold tracking-tight sm:text-4xl">
									Want to try it on me first?
								</p>
							</LandingBubble>
						</div>
						<LandingSeat free />
						<span className={styles.yours}>You</span>
					</span>
					<LandingSeat className={styles.beside} taken>
						<Hephaestus mood="glad" looks="left" stands={false} />
						<HephaestusHand side="left" />
						<HephaestusHand side="right" />
					</LandingSeat>
					<LandingSeat />
					<LandingSeat />
				</LandingSeatRow>
				<Microphone />
			</div>
		</section>
	);
}
