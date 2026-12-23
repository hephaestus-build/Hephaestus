import { cn } from "cn";

import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { Badge } from "@/components/ui/badge";

import type { StyleWithCustomProperties } from "./custom-properties";
import { HephaestusHolds } from "./Hephaestus";
import {
	LandingCard,
	LandingNote,
	LandingNoteText,
	LandingPractice,
	LandingWorkItem,
} from "./LandingCards";
import { LandingSeat } from "./LandingSeat";
import styles from "./LandingScenes.module.css";

const TEST = [
	{ line: 21, text: 'it("sells the last seat once", async () => {' },
	{ line: 22, text: "  const answers = await bookTwiceAtOnce();" },
	{ line: 23, text: '  expect(answers).toEqual(["yes", "sold out"]);' },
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
			<div className={styles.row}>
				{["a", "b", "c", "d", "e", "f", "g", "h"].map((seat) => (
					<LandingSeat key={seat} />
				))}
				<span className={styles.sold}>
					<Ticket tilt={-5} />
					<LandingSeat free />
				</span>
				<LandingSeat />
				<LandingSeat />
			</div>
		</div>
	);
}

/** The fix with its test, held up by Hephaestus. */
export function LandingLastSeatIllustration() {
	const { icon: MetIcon, badgeVariant, label } = OUTCOME_DEFS.MET;
	return (
		<figure className={styles.lastSeat}>
			<HephaestusHolds mood="glad" className="mx-auto max-w-2xl">
				<LandingCard tilt={-1.5}>
					<LandingWorkItem kind="pull request" number={418} title="Prevent double bookings" />
					<div className="overflow-x-auto border-t py-2 font-mono text-xs leading-relaxed sm:text-sm">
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
				<LandingNote tilt={1.2} className="sm:ml-auto sm:max-w-md">
					<LandingPractice name="Include tests with the change" color="amber" />
					<LandingNoteText>
						<Badge variant={badgeVariant} className="mb-1.5">
							<MetIcon />
							{label}
						</Badge>
						<p className="text-base">
							Your test starts both bookings at once. Only one of them gets the seat.
						</p>
					</LandingNoteText>
				</LandingNote>
			</HephaestusHolds>
			<figcaption className="mt-5 text-right text-sm text-muted-foreground">
				Example · A fix for the last seat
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
			<div className={cn(styles.wrap, "grid items-center gap-14 lg:grid-cols-2")}>
				<div>
					<h2 id="landing-work-heading" className={styles.headline}>
						I can point out what’s worth keeping.
					</h2>
					<p className="mt-6 max-w-xl text-lg leading-relaxed text-pretty text-muted-foreground sm:text-xl">
						Your team chooses what I look for, like a clear explanation or a test for a fix. On
						GitHub and GitLab, I can leave a suggestion right beside your change.
					</p>
				</div>
				<LandingLastSeatIllustration />
			</div>
			<LastRow />
		</section>
	);
}
