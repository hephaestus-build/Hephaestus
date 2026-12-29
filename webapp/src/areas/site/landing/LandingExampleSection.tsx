import { Link } from "@tanstack/react-router";
import { cn } from "cn";
import {
	ArrowRight,
	GitCommitHorizontal,
	History,
	MessagesSquare,
	Signpost,
	Users,
} from "lucide-react";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { DocLink } from "@/components/patterns/details/DocLink";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { Card } from "@/components/ui/card";
import { InlineLink } from "@/components/ui/inline-link";
import type { DocKey } from "@/lib/doc-targets";
import styles from "./LandingIllustration.module.css";

const POINTS = [
	{
		Icon: Signpost,
		title: "Choose your goal.",
		body: "Tell Hephaestus what you want to get better at. You choose one workspace where it can use your goal in private answers in the app.",
	},
	{
		Icon: MessagesSquare,
		title: "Come back to a conversation.",
		body: "After the demo, tell Hephaestus how it went. Ask what you could try next time.",
	},
	{
		Icon: Users,
		title: "Learn from your team.",
		body: "A practice is a way of working your team agrees on, such as testing a change. Hephaestus can show you where you followed a practice and where you missed it.",
	},
	{
		Icon: History,
		title: "Look back at your progress.",
		body: "Your Practices page shows what keeps coming up and what you’re doing well.",
	},
];

/** The shipped example's revised commit: its cited test, lines 58–60. */
const TEST = [
	{ line: 58, text: 'it("rounds after the discount", () => {' },
	{ line: 59, text: "  expect(cartTotal([item(9.99)], 0.15)).toBe(8.49);" },
	{ line: 60, text: "});" },
];

const OTHER_READERS = [
	{ ask: "Teaching a course?", link: "Use Hephaestus in a course", doc: "useInACourse" },
	{ ask: "Running it for a team?", link: "What you need", doc: "teamRequirements" },
] satisfies { ask: string; link: string; doc: DocKey }[];

function LandingRevisionIllustration({ className }: { className?: string }) {
	const MetIcon = OUTCOME_DEFS.MET.icon;
	return (
		<figure className={className}>
			<figcaption className="mb-4 flex items-center gap-2 text-sm text-muted-foreground">
				<span className="size-1.5 rounded-full bg-brand" aria-hidden="true" />
				Illustration · example work and feedback
				<span className="sr-only">
					: a new commit adds a test that takes 15% off 9.99 and expects 8.49. Hephaestus looks
					again: a test now checks the discounted total from the bug report.
				</span>
			</figcaption>
			<div className={styles.flow} aria-hidden="true">
				<Card flush>
					<p className="flex items-center gap-2 border-b border-border px-4 py-3 text-base font-semibold">
						<GitCommitHorizontal className="size-4 shrink-0 text-muted-foreground" />
						You add the test
					</p>
					<p className="border-b border-border bg-muted/50 px-4 py-1.5 font-mono text-sm text-muted-foreground">
						test/cart/total.test.ts
					</p>
					<div className={cn(styles.code, "py-2 font-mono")}>
						{TEST.map(({ line, text }) => (
							<p key={line} className="flex gap-3 bg-success-wash px-4">
								<span className="w-6 shrink-0 text-right text-muted-foreground tabular-nums">
									{line}
								</span>
								<span className={styles.codeText}>{text}</span>
							</p>
						))}
					</div>
				</Card>

				<ArrowRight className={cn(styles.arrow, "size-7")} />

				<div className={styles.followUp}>
					<div className="flex items-center gap-2.5">
						<HephaestusMark size={36} />
						<p className="flex flex-col">
							<span className="text-base leading-tight font-semibold">Hephaestus</span>
							<span className="text-sm text-muted-foreground">Looked again</span>
						</p>
					</div>
					<p className="mt-3 flex items-start gap-2 text-lg leading-snug font-bold">
						<MetIcon className="mt-1 size-4.5 shrink-0 text-success" />A test now checks the
						discounted total from the bug report
					</p>
					<p className="mt-1 text-base leading-relaxed text-muted-foreground">
						The new commit adds a test that takes 15% off 9.99 and expects 8.49. With the old
						rounding, it fails.
					</p>
				</div>
			</div>
		</figure>
	);
}

export function LandingExampleSection() {
	return (
		<section
			aria-labelledby="landing-example-heading"
			className="w-full border-t border-border bg-muted/30 py-14 text-foreground md:py-24"
		>
			<div className="mx-auto flex w-full max-w-6xl flex-col px-4 min-[1200px]:px-0 sm:px-6">
				<h2
					id="landing-example-heading"
					className="mb-8 text-3xl type-display text-balance sm:text-5xl"
				>
					How Hephaestus gets to know you
				</h2>
				<ul className="mb-16 grid gap-x-8 gap-y-10 sm:grid-cols-2 lg:grid-cols-4">
					{POINTS.map(({ Icon, title, body }) => (
						<li key={title} className="flex flex-col gap-2">
							<Icon className="size-7 text-highlight" aria-hidden="true" />
							<h3 className="mt-2 text-lg font-semibold">{title}</h3>
							<p className="text-base leading-relaxed text-muted-foreground">{body}</p>
						</li>
					))}
				</ul>
				<h2 className="max-w-3xl text-3xl type-display text-balance sm:text-5xl">
					Learn from a change you made.
				</h2>
				<p className="mt-4 max-w-prose text-lg leading-relaxed text-muted-foreground">
					You fixed a rounding error in a shopping cart. Hephaestus noticed that no test covers the
					discount from the bug report. You add one and ask Hephaestus to check again.{" "}
					<InlineLink render={<Link to="/example" />}>See an example of feedback</InlineLink>
				</p>

				<LandingRevisionIllustration className="mt-10" />

				<ul className="mt-12 flex flex-col gap-2 text-base">
					{OTHER_READERS.map(({ ask, link, doc }) => (
						<li key={link}>
							<span className="text-muted-foreground">{ask}</span>{" "}
							<DocLink doc={doc} className="inline-block">
								{link}
							</DocLink>
						</li>
					))}
				</ul>
			</div>
		</section>
	);
}
