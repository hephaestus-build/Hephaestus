import { cn } from "cn";
import {
	ArrowRight,
	GitCommitHorizontal,
	History,
	ScanSearch,
	Signpost,
	Users,
} from "lucide-react";
import { HephaestusLogoMark } from "@/components/brand/HephaestusLogo";
import { DocLink } from "@/components/common/DocLink";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { Card } from "@/components/ui/card";
import type { DocKey } from "@/lib/doc-targets";
import styles from "./LandingIllustration.module.css";

const POINTS = [
	{
		Icon: Users,
		title: "It knows what your team values.",
		body: "A practice is a way of working your team agrees on, such as writing issues someone can act on or testing a change. Your team picks them, and Hephaestus checks your work against those.",
	},
	{
		Icon: ScanSearch,
		title: "It shows you why.",
		body: "Each piece of feedback points to the lines or the place it looked, so you can check it.",
	},
	{
		Icon: Signpost,
		title: "You decide.",
		body: "Fix the work, ask why, or disagree. No scores, grades or ranks.",
	},
	{
		Icon: History,
		title: "It remembers.",
		body: "Your Practice profile keeps what keeps coming up, and what is going well.",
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
export function LandingRevisionIllustration({ className }: { className?: string }) {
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
						<HephaestusLogoMark className="size-9" />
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
			<div className="mx-auto flex w-full max-w-6xl flex-col px-4 md:px-6">
				<h2
					id="landing-example-heading"
					className="max-w-3xl text-3xl font-bold tracking-display text-balance sm:text-5xl"
				>
					Fix the work, ask why, or disagree.
				</h2>
				<p className="mt-4 max-w-prose text-lg leading-relaxed text-muted-foreground">
					The feedback is yours to act on. When you change the work, Hephaestus can look again.
				</p>

				<LandingRevisionIllustration className="mt-10" />

				<ul className="mt-16 grid gap-x-8 gap-y-10 sm:grid-cols-2 lg:grid-cols-4">
					{POINTS.map(({ Icon, title, body }) => (
						<li key={title} className="flex flex-col gap-2">
							<Icon className="size-7 text-highlight" aria-hidden="true" />
							<h3 className="mt-2 text-lg font-semibold">{title}</h3>
							<p className="text-base leading-relaxed text-muted-foreground">{body}</p>
						</li>
					))}
				</ul>

				<ul className="mt-12 flex flex-col gap-2 text-base">
					{OTHER_READERS.map(({ ask, link, doc }) => (
						<li key={link}>
							<span className="text-muted-foreground">{ask}</span>{" "}
							<DocLink doc={doc} className="inline-block py-0.5 font-medium">
								{link}
							</DocLink>
						</li>
					))}
				</ul>
			</div>
		</section>
	);
}
