import { cn } from "cn";
import { useState } from "react";

import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";

import { Hephaestus, HephaestusHand, type HephaestusMood } from "./Hephaestus";
import { LandingCard, LandingMessage, LandingNote, LandingNoteText } from "./LandingCards";
import { LandingSeat, LandingSeatRow } from "./LandingSeat";
import styles from "./LandingRehearsalSection.module.css";
import section from "./LandingSection.module.css";

interface Try {
	label: string;
	mood: HephaestusMood;
	you: string;
	hephaestus: string;
}

const TALK: Try = {
	label: "Open a talk",
	mood: "glad",
	you: "How about this? “We both bought the last seat. Which of us gets to sit down?”",
	hephaestus:
		"I’d pause right there. Give them a moment to pick a side. Then show them the two windows.",
};

/** Each answer rests on what the person says, or on work and documents that Hephaestus can read in the app. */
const TRIES: readonly Try[] = [
	TALK,
	{
		label: "Explain a decision",
		mood: "curious",
		you: "How do I explain why we still offer paper tickets?",
		hephaestus:
			"Start at the door. Your note from Friday says the phones had no signal there. A paper ticket still works.",
	},
	{
		label: "Lead a meeting",
		mood: "calm",
		you: "I’m leading my first meeting on Thursday. Where do I start?",
		hephaestus:
			"I’d start with the question on your agenda that needs everyone in the room. “Who needs a seat near the front?”",
	},
	{
		label: "Give feedback",
		mood: "quiet",
		you: "I lost row G as I scrolled the seat map. How do I say that kindly?",
		hephaestus:
			"I’d focus on your experience with the map. What would have helped you keep row G in view?",
	},
];

/** The evening before the talk: an empty hall, and Hephaestus in the front row. */
export function LandingRehearsalSection() {
	const [active, setActive] = useState(TALK.label);
	const mood = TRIES.find(({ label }) => label === active)?.mood ?? TALK.mood;
	return (
		<div className="dark">
			<section
				aria-labelledby="landing-ask-heading"
				className={cn(section.night, styles.evening, "pt-20 sm:pt-24")}
			>
				<span className={styles.spot} aria-hidden="true" />
				<div className={cn(section.wrap, "grid items-start gap-12 lg:grid-cols-2 lg:gap-16")}>
					<div>
						<h2 id="landing-ask-heading" className={section.headline}>
							Want to try it on me first?
						</h2>
						<p className="mt-6 max-w-lg text-lg leading-relaxed text-pretty text-muted-foreground sm:text-xl">
							In the app, ask me how to explain a decision or give a teammate feedback. In Slack,
							send me a direct message about your team’s practices.
						</p>
					</div>
					<Tabs
						value={active}
						onValueChange={(value) => {
							if (value !== null) {
								setActive(value);
							}
						}}
						className="gap-5"
					>
						<TabsList
							aria-label="What you could try on Hephaestus"
							className="grid w-full grid-cols-2 group-data-[orientation=horizontal]/tabs:h-auto sm:inline-flex sm:w-fit"
						>
							{TRIES.map(({ label }) => (
								<TabsTrigger key={label} value={label} className="py-1.5 xl:px-2 xl:text-base">
									{label}
								</TabsTrigger>
							))}
						</TabsList>
						{TRIES.map(({ label, you, hephaestus }) => (
							<TabsContent key={label} value={label}>
								<LandingCard tilt={1}>
									<div className="p-5">
										<LandingMessage from="you">
											<p className="text-xl leading-snug sm:text-2xl">{you}</p>
										</LandingMessage>
									</div>
								</LandingCard>
								<LandingNote tilt={-1} className={styles.answer}>
									<LandingNoteText answer>
										<p className="text-lg leading-snug sm:text-xl">{hephaestus}</p>
									</LandingNoteText>
								</LandingNote>
							</TabsContent>
						))}
						<p className="text-right text-sm text-muted-foreground">
							Example · The night before your first talk
						</p>
					</Tabs>
				</div>
				<div className={styles.stalls}>
					<LandingSeatRow className={styles.back}>
						{["a", "b", "c", "d", "e", "f", "g", "h"].map((seat) => (
							<LandingSeat key={seat} />
						))}
					</LandingSeatRow>
					<LandingSeatRow>
						<LandingSeat />
						<LandingSeat />
						<LandingSeat />
						<LandingSeat taken>
							<Hephaestus mood={mood} looks="right" stands={false} follows />
							<HephaestusHand side="left" />
							<HephaestusHand side="right" />
						</LandingSeat>
						<LandingSeat />
						<LandingSeat />
						<LandingSeat />
					</LandingSeatRow>
				</div>
			</section>
		</div>
	);
}
