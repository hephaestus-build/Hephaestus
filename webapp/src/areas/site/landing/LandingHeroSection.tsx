import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import { ArrowRight, LockKeyhole } from "lucide-react";
import { useState } from "react";

import { DocLink } from "@/components/common/DocLink";
import { GitHubIcon, GitLabIcon, OutlineIcon, SlackIcon } from "@/components/icons/brand";
import { Button } from "@/components/ui/button";

import { Hephaestus, type HephaestusMood } from "./Hephaestus";
import {
	LandingBubble,
	LandingCard,
	LandingGoal,
	LandingGoingWell,
	LandingMessage,
	LandingNote,
	LandingNoteText,
	LandingReview,
	LandingWorkItem,
} from "./LandingCards";
import styles from "./LandingHero.module.css";

const TOOLS = [
	{ name: "GitHub", Icon: GitHubIcon },
	{ name: "GitLab", Icon: GitLabIcon },
	{ name: "Slack", Icon: SlackIcon },
	{ name: "Outline", Icon: OutlineIcon },
];

const CARDS = [
	{
		about: "strength",
		side: "left",
		mood: "glad",
		card: (
			<LandingWorkItem kind="issue" number={412} title="Two tickets for the last seat">
				<p className="text-sm leading-snug text-muted-foreground">
					I opened the booking page in two windows. Both let me buy the last seat.
				</p>
			</LandingWorkItem>
		),
		note: (
			<>
				<LandingGoingWell />
				<p className="mt-1.5">You mentioned both windows, so a teammate can try the same steps.</p>
			</>
		),
	},
	{
		about: "goal",
		side: "right",
		mood: "curious",
		card: <LandingGoal />,
		note: <p>I’ll keep this here for you. You can change it anytime.</p>,
	},
	{
		about: "question",
		side: "left",
		mood: "thinking",
		card: (
			<div className="p-3.5">
				<LandingMessage from="you">
					<p className="text-base leading-snug">
						My first talk is tomorrow. How do I open with the booking bug?
					</p>
				</LandingMessage>
			</div>
		),
		note: (
			<p>
				I’d start with the two windows in issue{" "}
				<span className="underline underline-offset-2">#412</span>. Imagine both ticket holders show
				up. What happens next?
			</p>
		),
	},
	{
		about: "feedback",
		side: "right",
		mood: "glad",
		card: (
			<LandingReview number={431}>
				I had to check every row to find two seats together. Could we highlight pairs?
			</LandingReview>
		),
		note: (
			<>
				<LandingGoingWell />
				<p className="mt-1.5">
					I’d keep “every row.” It tells your teammate why highlighting pairs would help.
				</p>
			</>
		),
	},
] as const;

export function LandingHeroSection() {
	const [mood, setMood] = useState<HephaestusMood>("calm");

	return (
		<section
			aria-labelledby="landing-hero-heading"
			className="w-full overflow-x-clip bg-background text-foreground"
		>
			<div className={styles.hero}>
				<div className={cn(styles.copy, "flex flex-col items-center text-center")}>
					<div className={styles.speaks}>
						<Hephaestus mood={mood} follows />
						<LandingBubble tail="left" speaker="Hephaestus says:">
							<p className="text-lg leading-snug font-bold tracking-tight sm:text-2xl">
								Hi, I’m Hephaestus.
							</p>
							<p className="mt-0.5 text-base leading-snug text-balance sm:text-lg">
								What are you learning these days?
							</p>
						</LandingBubble>
					</div>

					<h1 id="landing-hero-heading" className={cn(styles.headline, "mt-4 sm:mt-6")}>
						Your personal <span className={styles.underlined}>AI mentor.</span>
					</h1>

					<p className="mt-7 max-w-xl text-lg leading-relaxed text-pretty sm:text-xl">
						<strong>Let’s start with what you do well.</strong>{" "}
						<span className="text-muted-foreground">
							I can show you examples from your own work and help you decide what to try next.
						</span>
					</p>

					<Button size="lg" className="mt-7 w-full sm:w-auto" render={<Link to="/example" />}>
						See how I give feedback
						<ArrowRight data-icon="inline-end" />
					</Button>

					<p className="mt-6 text-sm leading-relaxed text-balance">
						<LockKeyhole
							className="mr-1.5 inline size-4 align-[-0.2em] text-highlight"
							aria-hidden="true"
						/>
						Your goal and your Practice profile are private.{" "}
						<DocLink doc="whoCanSeeWhat">Who can see what</DocLink>
					</p>

					<ul
						aria-label="I work with"
						className="mt-6 flex flex-wrap items-center justify-center gap-x-5 gap-y-2 text-sm font-medium text-muted-foreground"
					>
						{TOOLS.map(({ name, Icon }) => (
							<li key={name} className="inline-flex items-center gap-1.5">
								<Icon className="size-4" />
								{name}
							</li>
						))}
					</ul>

					<p className="mt-6 text-sm text-balance text-muted-foreground">
						The cards show an example. I’m an AI. I can make mistakes.
					</p>
				</div>

				<figure className={styles.scene}>
					<ol className={styles.cards}>
						{CARDS.map(({ about, side, mood: reaction, card, note }, index) => (
							<li
								key={about}
								className={styles.cluster}
								data-side={side}
								data-about={about}
								onPointerEnter={(event) => {
									if (event.pointerType !== "touch") {
										setMood(reaction);
									}
								}}
								onPointerLeave={() => {
									setMood("calm");
								}}
							>
								<LandingCard tilt={index === 0 || index === 3 ? -2.5 : 2.5}>{card}</LandingCard>
								<LandingNote tilt={index === 0 || index === 3 ? 2 : -2} side={side}>
									<LandingNoteText answer={about === "question"}>{note}</LandingNoteText>
								</LandingNote>
							</li>
						))}
					</ol>
				</figure>
			</div>
		</section>
	);
}
