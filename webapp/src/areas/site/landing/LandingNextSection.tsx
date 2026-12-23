import { cn } from "cn";

import { Hephaestus } from "./Hephaestus";
import { LandingBubble } from "./LandingCards";
import { LandingSeat } from "./LandingSeat";
import styles from "./LandingScenes.module.css";

/** Years later the seat in the front row is the reader's, and Hephaestus steps aside. */
export function LandingNextSection() {
	return (
		<section aria-labelledby="landing-next-heading" className={cn(styles.next, "pt-20 sm:pt-28")}>
			<div className={cn(styles.wrap, "grid items-end gap-6 lg:grid-cols-[1.3fr_1fr] lg:gap-16")}>
				<div>
					<p className="mb-4 text-lg font-semibold text-highlight">Where I’m headed</p>
					<h2 id="landing-next-heading" className={styles.headline}>
						I’d love to hear about two first talks.
					</h2>
				</div>
				<p className="max-w-xl text-lg leading-relaxed text-pretty text-muted-foreground sm:text-xl">
					Imagine I check in after yours, on a day you choose. Years later, you’re leading a meeting
					and it’s your turn to ask a first-time speaker, “Want to try it on me first?”
				</p>
			</div>
			<div className={cn(styles.turn, "pt-28")}>
				<LandingSeat className={styles.wide} />
				<LandingSeat className={styles.wide} />
				<div className={styles.asks}>
					<div>
						<LandingBubble tail="down" speaker="You, years later:">
							<p className="text-2xl leading-tight font-bold tracking-tight sm:text-4xl">
								Want to try it on me first?
							</p>
						</LandingBubble>
					</div>
					<LandingSeat taken />
				</div>
				<LandingSeat className={styles.wide} />
				<span className={styles.aside}>
					<Hephaestus mood="glad" looks="left" />
				</span>
			</div>
		</section>
	);
}
