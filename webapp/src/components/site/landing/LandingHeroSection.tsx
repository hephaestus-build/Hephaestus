import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import { ArrowRight, CircleDot, Lightbulb } from "lucide-react";
import type { ReactNode } from "react";
import { HephaestusLogoMark } from "@/components/brand/HephaestusLogo";
import { DocLink } from "@/components/common/DocLink";
import { GitHubIcon, GitLabIcon, OutlineIcon, SlackIcon } from "@/components/icons/brand";
import { getGroupVisual } from "@/components/practice-vocabulary/group-visuals";
import { Badge } from "@/components/ui/badge";
import { Bubble, BubbleContent } from "@/components/ui/bubble";
import { Button } from "@/components/ui/button";
import { Card } from "@/components/ui/card";
import styles from "./LandingIllustration.module.css";

const PROVIDERS = [
	{ name: "GitHub", Icon: GitHubIcon },
	{ name: "GitLab", Icon: GitLabIcon },
	{ name: "Slack", Icon: SlackIcon },
	{ name: "Outline", Icon: OutlineIcon },
];

/** The shipped example's change. Lines 41–42 are its cited quote; the lines around them frame it. */
const BEFORE = { line: 40, text: "  const subtotal = sum(items);" };
const CITED = [
	{ line: 41, text: "  const discounted = subtotal * (1 - discount);" },
	{ line: 42, text: "  return Math.round(discounted * 100) / 100;" },
];
const AFTER = { line: 43, text: "}" };

/** Testing your changes, the example practice's group, in the icon it has in the product. */
const testing = getGroupVisual("TestTube", "amber");

function CodeLine({ line, text }: { line: number; text: string }) {
	return (
		<p className="flex gap-3 px-4">
			<span className="w-6 shrink-0 text-right text-muted-foreground tabular-nums">{line}</span>
			<span className={styles.codeText}>{text}</span>
		</p>
	);
}

const ILLUSTRATION_LABEL = "Illustration · example work and feedback";

function IllustrationLabel({ children }: { children?: ReactNode }) {
	return (
		<figcaption className="mb-3 flex items-center gap-2 text-sm text-muted-foreground">
			<span className="size-1.5 shrink-0 rounded-full bg-brand" aria-hidden="true" />
			{ILLUSTRATION_LABEL}
			{children}
		</figcaption>
	);
}

/**
 * The reader's work with the mentor's note on it: one pull request, the lines Hephaestus looked at
 * ringed in the brand blue, and the note with its next step. Neutral work, blue mentor.
 */
function WorkedChange() {
	const GroupIcon = testing.Icon;
	return (
		<figure className={styles.work}>
			<IllustrationLabel>
				<span className="sr-only">
					: an open pull request, #34, “Fix rounding of discounts in the cart total”. Hephaestus
					rings lines 41 and 42 of src/cart/total.ts and notes: no test covers a discounted total.
					The bug report’s case, 15% off 9.99, appears in no test. Next step: add a test that takes
					15% off 9.99 and expects 8.49.
				</span>
			</IllustrationLabel>

			<div aria-hidden="true">
				<Card flush>
					<div className="flex flex-col gap-1.5 border-b border-border px-4 py-3">
						<span className="flex items-center gap-2 text-sm text-muted-foreground">
							<Badge variant="outline">
								<CircleDot />
								Open
							</Badge>
							<span className="font-mono">example/web-shop #34</span>
						</span>
						<p className="text-base font-semibold">Fix rounding of discounts in the cart total</p>
					</div>
					<p className="border-b border-border bg-muted/50 px-4 py-1.5 font-mono text-sm text-muted-foreground">
						src/cart/total.ts
					</p>
					<div className={cn(styles.code, "py-2 font-mono")}>
						<CodeLine {...BEFORE} />
						<div className={styles.cited}>
							{CITED.map((line) => (
								<CodeLine key={line.line} {...line} />
							))}
							<svg
								className={styles.ring}
								viewBox="0 0 400 60"
								preserveAspectRatio="none"
								aria-hidden="true"
							>
								<path
									pathLength={1}
									d="M14 4 C 120 1, 300 2, 388 4 C 396 5, 397 12, 397 30 C 397 47, 396 55, 386 56 C 280 59, 120 58, 14 57 C 5 56, 3 49, 3 30 C 3 13, 5 6, 16 4"
								/>
							</svg>
						</div>
						<CodeLine {...AFTER} />
					</div>
				</Card>

				<div className={styles.note}>
					<div className="flex items-center gap-2.5">
						<HephaestusLogoMark className="size-9" />
						<p className="flex flex-col">
							<span className="text-base leading-tight font-semibold">Hephaestus</span>
							<span className="inline-flex items-center gap-1 text-sm text-muted-foreground">
								<GroupIcon className="size-3.5 shrink-0" />
								Include tests with the change
							</span>
						</p>
					</div>
					<p className="mt-3 text-lg leading-snug font-bold">No test covers a discounted total</p>
					<p className="mt-1 text-base leading-relaxed text-muted-foreground">
						The bug report’s case, 15% off 9.99, appears in no test. If the old rounding comes back,
						nothing fails.
					</p>
					<p className="mt-3 flex items-start gap-2 rounded-lg border border-highlight/40 bg-highlight-wash px-3 py-2 text-base">
						<Lightbulb className="mt-1 size-4 shrink-0 text-highlight" />
						<span>
							<span className="font-semibold">Next step:</span> Add a test that takes 15% off 9.99
							and expects 8.49.
						</span>
					</p>
				</div>
			</div>
		</figure>
	);
}

/**
 * The mentor's voice above the fold on a phone, where the full illustration falls below it: the
 * example's finding in one line. Hidden where the illustration sits beside the copy.
 */
function PhoneMentorLine() {
	return (
		<figure className="mt-6 lg:hidden">
			<IllustrationLabel>
				<span className="sr-only">
					: Hephaestus says, about a pull request that fixes discount rounding: no test covers a
					discounted total.
				</span>
			</IllustrationLabel>
			<Bubble variant="speech" className="w-full max-w-full" aria-hidden="true">
				<BubbleContent className="w-full">
					<div className="flex items-start gap-3">
						<HephaestusLogoMark className="size-9" />
						<p className="text-base leading-snug">
							<span className="font-semibold">No test covers a discounted total.</span>{" "}
							<span className="text-muted-foreground">Add one that takes 15% off 9.99.</span>
						</p>
					</div>
				</BubbleContent>
			</Bubble>
		</figure>
	);
}

export function LandingHeroSection() {
	return (
		<section
			aria-labelledby="landing-hero-heading"
			className="w-full bg-background text-foreground"
		>
			<div className="mx-auto w-full max-w-6xl px-4 md:px-6">
				<div className={styles.stage}>
					<div>
						<p className="text-base font-medium text-muted-foreground">Open source · from TUM</p>
						<h1
							id="landing-hero-heading"
							className="mt-3 text-4xl font-bold tracking-display text-balance sm:text-5xl lg:text-6xl"
						>
							Your personal <span className={styles.underlined}>AI mentor.</span>
						</h1>
						<p className="mt-7 max-w-xl text-lg leading-relaxed text-pretty sm:text-xl">
							<strong>Get better at the work you already do.</strong> Hephaestus reads your pull
							requests and issues, and it can tell you what matters, why, and what to try next.
						</p>

						<div className="mt-7 flex flex-col gap-3 sm:flex-row sm:items-center sm:gap-6">
							<Button
								size="lg"
								variant="highlight"
								render={<Link to="/example" />}
								className="w-full sm:w-auto"
							>
								See a worked example
								<ArrowRight data-icon="inline-end" />
							</Button>
							<DocLink doc="firstSteps" className="self-center py-0.5 text-base font-medium">
								Run it yourself
							</DocLink>
						</div>

						<PhoneMentorLine />

						<p className="mt-6 text-base text-muted-foreground">
							In a course or team? Ask them for its Hephaestus address, then sign in.
						</p>

						<div className="mt-6 flex flex-wrap items-center gap-x-5 gap-y-2 text-base text-muted-foreground">
							<p id="landing-providers">Works with</p>
							<ul
								aria-labelledby="landing-providers"
								className="flex flex-wrap items-center gap-x-4 gap-y-2 font-medium text-foreground"
							>
								{PROVIDERS.map(({ name, Icon }) => (
									<li key={name} className="inline-flex items-center gap-1.5">
										<Icon className="size-4" />
										{name}
									</li>
								))}
							</ul>
						</div>
					</div>

					<WorkedChange />
				</div>
			</div>
		</section>
	);
}
