import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import { ArrowRight, CircleCheck, LockKeyhole, Target } from "lucide-react";

import { DocLink } from "@/components/common/DocLink";
import { GitHubIcon, GitLabIcon, OutlineIcon, SlackIcon } from "@/components/icons/brand";
import { STANDING_LABEL } from "@/components/practice-vocabulary/standing-words";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";

import { HephaestusSpeaks } from "./HephaestusFigure";
import {
	LandingCard,
	LandingCluster,
	LandingNextStep,
	LandingNote,
	LandingNoteText,
	LandingPractice,
	LandingPullRequest,
} from "./LandingCards";
import styles from "./LandingScene.module.css";

const TOOLS = [
	{ name: "GitHub", Icon: GitHubIcon },
	{ name: "GitLab", Icon: GitLabIcon },
	{ name: "Slack", Icon: SlackIcon },
	{ name: "Outline", Icon: OutlineIcon },
];

/** One small project: a goal, a pull request that went well, a question about the next one, and its next step. */
function LandingCards() {
	return (
		<ol className={styles.cards}>
			<LandingCluster side="left" about="strength">
				<LandingCard tilt={-2.5}>
					<LandingPullRequest state="MERGED" number={412} title="Add CSV export">
						<span className="inline-flex items-center gap-1 text-provider-success-foreground">
							<CircleCheck className="size-3.5" aria-hidden="true" />
							12 checks passed
						</span>
						<span>4 files</span>
					</LandingPullRequest>
				</LandingCard>
				<LandingNote tilt={2}>
					<LandingPractice name="Keep the change reviewable" color="sky" />
					<LandingNoteText>
						<Badge variant="success" className="mb-1.5">
							<CircleCheck />
							{STANDING_LABEL.STRENGTH}
						</Badge>
						<p>You moved the rename out first, so this change does one thing.</p>
					</LandingNoteText>
				</LandingNote>
			</LandingCluster>

			<LandingCluster side="right" about="goal">
				<LandingCard tilt={2.5}>
					<div className="flex flex-col gap-2 p-3.5">
						<p className="flex items-center gap-1.5 text-xs text-muted-foreground">
							<Target className="size-3.5" aria-hidden="true" />
							Our work
						</p>
						<p className="text-sm font-medium">What do you want to get better at?</p>
						<p className="rounded-lg border border-input px-2.5 py-2 text-sm leading-snug">
							Making changes that are easy to review.
						</p>
					</div>
				</LandingCard>
				<LandingNote tilt={-2}>
					<LandingNoteText>
						<p>Your goal, in your words. Only you can see it.</p>
					</LandingNoteText>
				</LandingNote>
			</LandingCluster>

			<LandingCluster side="left" about="question">
				<LandingCard tilt={2.5}>
					<div className="flex flex-col gap-1.5 p-3.5">
						<p className="text-xs text-muted-foreground">
							<span className="font-semibold text-foreground">You</span> 10:42
						</p>
						<p className="text-base leading-snug">How do I keep the PDF export easy to review?</p>
					</div>
				</LandingCard>
				<LandingNote tilt={-2}>
					<LandingNoteText>
						<p className="mb-1.5 flex items-center gap-1.5 text-xs text-muted-foreground">
							<span className="font-semibold text-foreground">Hephaestus</span>
							<Badge variant="muted">AI</Badge>
							10:42
						</p>
						<p>
							You did it on <span className="underline underline-offset-2">#412</span>: the rename
							went first, on its own. Do the same here.
						</p>
					</LandingNoteText>
				</LandingNote>
			</LandingCluster>

			<LandingCluster side="right" about="next-step">
				<LandingCard tilt={-2.5}>
					<LandingPullRequest state="OPEN" number={418} title="Add PDF export">
						<span className="font-mono">
							<span className="text-provider-success-foreground">+86</span>{" "}
							<span className="text-provider-danger-foreground">−4</span>
						</span>
						<span>3 files</span>
					</LandingPullRequest>
				</LandingCard>
				<LandingNote tilt={2}>
					<LandingPractice name="Include tests with the change" color="amber" />
					<LandingNoteText>
						<p>No test exports an empty report yet. If that breaks, nobody notices.</p>
					</LandingNoteText>
					<LandingNextStep>Export a report with no rows and check the PDF.</LandingNextStep>
				</LandingNote>
			</LandingCluster>
		</ol>
	);
}

interface LandingHeroSectionProps {
	onSignIn: () => void;
}

export function LandingHeroSection({ onSignIn }: LandingHeroSectionProps) {
	return (
		<section
			aria-labelledby="landing-hero-heading"
			className="w-full overflow-x-clip bg-background text-foreground"
		>
			<div className={styles.hero}>
				<div className={cn(styles.copy, "flex flex-col items-center text-center")}>
					<HephaestusSpeaks>
						<p className="text-lg leading-snug font-bold tracking-tight sm:text-2xl">
							Hi, I’m Hephaestus.
						</p>
						<p className="mt-0.5 text-base leading-snug sm:text-lg">
							What do you want to get better at?
						</p>
					</HephaestusSpeaks>

					<h1
						id="landing-hero-heading"
						className="mt-5 max-w-xl text-5xl font-bold tracking-display text-balance sm:text-7xl"
					>
						Your personal <span className={styles.underlined}>AI mentor.</span>
					</h1>

					<p className="mt-6 max-w-2xl text-lg leading-relaxed text-pretty sm:text-xl">
						<strong className="block sm:inline">Get better at the work you already do.</strong>{" "}
						<span className="text-muted-foreground">
							I show you what goes well in your pull requests and issues, and what to try next. You
							can always ask me why.
						</span>
					</p>

					<div className="mt-7 flex w-full flex-col gap-3 sm:w-auto sm:flex-row">
						<Button size="lg" render={<Link to="/example" />}>
							See an example of feedback
							<ArrowRight data-icon="inline-end" />
						</Button>
						<Button
							size="lg"
							variant="outline"
							className="hidden sm:inline-flex"
							onClick={onSignIn}
						>
							Sign in
						</Button>
					</div>

					<p className="mt-5 max-w-2xl text-sm leading-relaxed text-pretty">
						<LockKeyhole
							className="mr-1.5 inline size-4 align-[-0.2em] text-highlight"
							aria-hidden="true"
						/>
						Your goal, your Practice profile and our conversation are private to you.{" "}
						<DocLink doc="whoCanSeeWhat">Who can see what</DocLink>
					</p>

					<div className="-mx-2 mt-6 flex flex-wrap items-center justify-center gap-x-1.5 gap-y-2 text-sm text-muted-foreground sm:gap-2">
						<p id="landing-tools" className="w-full sm:w-auto">
							Works with
						</p>
						<ul aria-labelledby="landing-tools" className="contents">
							{TOOLS.map(({ name, Icon }) => (
								<Badge key={name} variant="secondary" size="lg" render={<li />}>
									<Icon />
									{name}
								</Badge>
							))}
						</ul>
					</div>

					<p className="mt-5 max-w-md text-sm leading-relaxed text-balance text-muted-foreground">
						Open source, from TUM. The cards show an example. I’m an AI and can be wrong, so check
						what I say.
					</p>
				</div>

				<figure className={styles.scene}>
					<figcaption className="sr-only">
						An example project, with what Hephaestus says about it.
					</figcaption>
					<LandingCards />
				</figure>
			</div>
		</section>
	);
}
