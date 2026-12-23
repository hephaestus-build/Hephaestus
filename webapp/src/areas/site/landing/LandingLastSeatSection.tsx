import { cn } from "cn";

import type { StyleWithCustomProperties } from "./custom-properties";
import { HephaestusHolds } from "./Hephaestus";
import {
	LandingCard,
	LandingGoingWell,
	LandingNextStep,
	LandingNote,
	LandingNoteText,
	LandingPractice,
	LandingWorkItem,
} from "./LandingCards";
import { LandingSeat, LandingSeatRow } from "./LandingSeat";
import styles from "./LandingLastSeatSection.module.css";
import section from "./LandingSection.module.css";

const TEST = [
	{ line: 21, text: 'it("sells seat G7 once", async () => {' },
	{ line: 22, text: "  const both = await bookTwice();" },
	{ line: 23, text: '  expect(both).toEqual(["yes", "no"]);' },
	{ line: 24, text: "});" },
];

function Ticket({ tilt }: { tilt: number }) {
	return (
		<div
			className={styles.ticket}
			style={{ "--tilt": `${tilt}deg` } satisfies StyleWithCustomProperties}
		>
			<p className="px-3 py-2 text-left text-sm leading-tight font-semibold">
				Admit one
				<span className="block text-xs font-normal text-muted-foreground">Saturday, 20:00</span>
			</p>
			<p className="px-3 py-2 font-mono text-lg font-bold">G7</p>
		</div>
	);
}

/** The row where the last seat is sold once: one ticket is good, the other one is not. */
function LastRow() {
	return (
		<div className={styles.lastRow} aria-hidden="true">
			<LandingSeatRow className={styles.lastSeats}>
				{["a", "b", "c", "d", "e", "f", "g", "h"].map((seat) => (
					<LandingSeat key={seat} />
				))}
				<span className={styles.sold}>
					<Ticket tilt={-5} />
					<LandingSeat free />
				</span>
				<LandingSeat />
				<LandingSeat />
			</LandingSeatRow>
		</div>
	);
}

/** One piece of feedback from start to end: the suggestion, the test, and the second look. */
export function LandingLastSeatIllustration() {
	return (
		<figure className={styles.lastSeat}>
			<HephaestusHolds mood="curious" className="mx-auto max-w-2xl">
				<LandingCard tilt={-1.5}>
					<LandingWorkItem kind="pull request" number={418} title="Prevent double bookings" />
				</LandingCard>
				<LandingNote tilt={1} className="sm:ml-auto sm:max-w-md">
					<LandingPractice name="Include tests with the change" color="amber" />
					<LandingNoteText>
						<p className="text-base">I’d turn your bug report into a test.</p>
					</LandingNoteText>
					<LandingNextStep>
						Start both bookings at once. Check that only one succeeds.
					</LandingNextStep>
				</LandingNote>
				<div className={styles.later}>
					<LandingCard tilt={-1}>
						<p className="px-3.5 pt-3 text-sm font-semibold">You add a test</p>
						<div className="overflow-x-auto pt-2 pb-3 font-mono text-xs leading-relaxed sm:text-sm">
							{TEST.map(({ line, text }) => (
								<p key={line} className="flex gap-3 bg-success-wash px-3.5">
									<span className="w-5 shrink-0 text-right text-muted-foreground tabular-nums">
										{line}
									</span>
									<span className="whitespace-pre-wrap">{text}</span>
								</p>
							))}
						</div>
					</LandingCard>
				</div>
				<div className={styles.later}>
					<LandingNote tilt={1} className="sm:ml-auto sm:max-w-md">
						<LandingNoteText>
							<p className="mb-1.5 flex items-center gap-2 text-sm font-semibold">
								I looked again
								<LandingGoingWell />
							</p>
							<p className="text-base">
								Your test starts both bookings at once and checks that only one person gets the
								seat.
							</p>
						</LandingNoteText>
					</LandingNote>
				</div>
			</HephaestusHolds>
			<figcaption className="mt-5 text-right text-sm text-balance text-muted-foreground">
				Example · A fix for double bookings. The second note appears on your Practice profile.
			</figcaption>
		</figure>
	);
}

export function LandingLastSeatSection() {
	return (
		<section
			aria-labelledby="landing-work-heading"
			className="w-full overflow-x-clip pt-10 sm:pt-16"
		>
			<div className={cn(section.wrap, "grid items-center gap-14 lg:grid-cols-2")}>
				<div>
					<h2 id="landing-work-heading" className={section.headline}>
						Can we still buy the last seat twice?
					</h2>
					<p className="mt-6 max-w-xl text-lg leading-relaxed text-pretty text-muted-foreground sm:text-xl">
						A practice is a way of working your team agrees on, like adding a test when you fix a
						bug. On GitHub and GitLab, I can suggest a next step right beside your change.
					</p>
				</div>
				<LandingLastSeatIllustration />
			</div>
			<LastRow />
		</section>
	);
}
