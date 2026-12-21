import { ArrowRightIcon, CheckIcon, FlaskConicalIcon } from "lucide-react";
import { type ReactElement, type ReactNode, useEffect, useId, useRef } from "react";

import type { ResultDetail } from "@/api/types.gen";
import { InlineLink } from "@/components/common/InlineLink";
import { PracticeFeedbackCard } from "@/components/practice-vocabulary/PracticeFeedbackCard";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";

import type { FeedbackExample } from "./feedback-example";

/** The example's three views, in the order a reader follows them. */
export const FEEDBACK_EXAMPLE_VIEWS = ["card", "evidence", "revision"] as const;
export type FeedbackExampleView = (typeof FEEDBACK_EXAMPLE_VIEWS)[number];

const STEP_NAMES: Record<FeedbackExampleView, string> = {
	card: "The feedback card",
	evidence: "What the review found",
	revision: "The revised work",
};

export interface FeedbackExamplePageProps {
	example: FeedbackExample;
	view: FeedbackExampleView;
	/** A link to one view of the example: a `render` slot, so each view has its own address and Back. */
	viewLink: (view: FeedbackExampleView) => ReactElement;
	/** A link back to the page the reader came from. */
	leaveLink: ReactElement;
	/** One observation of the example's work as a row, open, as the reviews of the work show it. */
	renderObservation: (result: ResultDetail) => ReactNode;
}

/**
 * A made-up piece of feedback that a new member can follow before their own first review: the card,
 * the review behind it with the lines it cites, and the revised work. It shows the real feedback
 * components, says on every view that it is an example, and has no control that saves or sends
 * anything: the card draws no rating, and no piece of work has an address.
 */
export function FeedbackExamplePage({
	example,
	view,
	viewLink,
	leaveLink,
	renderObservation,
}: FeedbackExamplePageProps) {
	const at = FEEDBACK_EXAMPLE_VIEWS.indexOf(view);
	const next = FEEDBACK_EXAMPLE_VIEWS.at(at + 1);
	const titleId = useId();
	const heading = useRef<HTMLHeadingElement>(null);
	const arrived = useRef(view);
	// A step change moves focus to the new step's heading, as a page change does; the first view
	// leaves focus where the router puts it.
	useEffect(() => {
		if (arrived.current !== view) {
			arrived.current = view;
			heading.current?.focus({ preventScroll: false });
		}
	}, [view]);
	const work = example.work.label;

	return (
		<div className="mx-auto flex w-full max-w-3xl flex-col gap-6">
			<Alert role="region" aria-labelledby={titleId}>
				<FlaskConicalIcon aria-hidden />
				<AlertTitle id={titleId}>This is an example, not your work</AlertTitle>
				<AlertDescription className="flex flex-col items-start gap-2">
					<p>
						A made-up pull request in a made-up web shop. Nothing you do here is sent, and your own
						feedback is not opened.
					</p>
					<Button variant="outline" size="sm" render={leaveLink}>
						Leave the example
					</Button>
				</AlertDescription>
			</Alert>
			<header className="flex flex-col gap-1">
				<h1 className="text-2xl font-semibold">Example: from feedback to its evidence</h1>
				<p className="text-muted-foreground">
					Follow one piece of feedback back to the lines it is about, then see the work after the
					author changed it.
				</p>
			</header>
			<nav aria-label="Steps of the example">
				<ol className="flex flex-col gap-1 sm:flex-row sm:gap-4">
					{FEEDBACK_EXAMPLE_VIEWS.map((step, index) => (
						<li key={step} className="flex items-center gap-2 text-sm">
							<span
								aria-hidden
								className="flex size-6 shrink-0 items-center justify-center rounded-full border text-xs tabular-nums"
							>
								{index < at ? <CheckIcon className="size-3.5" /> : index + 1}
							</span>
							{step === view ? (
								<span aria-current="step" className="font-medium">
									{STEP_NAMES[step]}
								</span>
							) : (
								<InlineLink render={viewLink(step)}>{STEP_NAMES[step]}</InlineLink>
							)}
						</li>
					))}
				</ol>
			</nav>
			<section aria-labelledby={`${titleId}-step`} className="flex flex-col gap-4">
				<h2
					ref={heading}
					id={`${titleId}-step`}
					tabIndex={-1}
					className="text-lg font-semibold focus-visible:outline-hidden"
				>
					{stepHeading(view, work)}
				</h2>
				<StepBody example={example} view={view} renderObservation={renderObservation} />
			</section>
			<div className="flex flex-wrap items-center justify-between gap-2 border-t pt-4">
				{next === undefined ? (
					<>
						<p className="text-muted-foreground">
							That is the whole way: a card, the lines it cites, and the work after it.
						</p>
						<Button size="sm" render={leaveLink}>
							Leave the example
						</Button>
					</>
				) : (
					<Button size="sm" render={viewLink(next)} className="ml-auto">
						Next: {STEP_NAMES[next]}
						<ArrowRightIcon aria-hidden />
					</Button>
				)}
			</div>
		</div>
	);
}

function stepHeading(view: FeedbackExampleView, work: string): string {
	switch (view) {
		case "card": {
			return "The feedback card";
		}
		case "evidence": {
			return `What the review found on ${work}`;
		}
		case "revision": {
			return `The revised work: ${work} after the new commit`;
		}
	}
}

function StepBody({
	example,
	view,
	renderObservation,
}: Pick<FeedbackExamplePageProps, "example" | "view" | "renderObservation">) {
	const work = example.work.label;
	switch (view) {
		case "card": {
			return (
				<Lead
					words={
						<>
							When reviews find the same problem in two pieces of work, Hephaestus can show a
							feedback card. This one is about tests, and {work} is one of its two pieces of work.
						</>
					}
				>
					<PracticeFeedbackCard card={example.card} />
				</Lead>
			);
		}
		case "evidence": {
			return (
				<Lead
					words={
						<>
							The first review of {work}, “{example.work.title}”. Each problem cites the lines it is
							about, and says what the review looked for and where.
						</>
					}
				>
					<ResultCard>{renderObservation(example.found)}</ResultCard>
				</Lead>
			);
		}
		case "revision": {
			return (
				<Lead
					words={
						<>
							The author added a test and pushed again. The next review of {work} found the test and
							cites it.
						</>
					}
				>
					<ResultCard>{renderObservation(example.revised)}</ResultCard>
				</Lead>
			);
		}
	}
}

function Lead({ words, children }: { words: ReactNode; children: ReactNode }) {
	return (
		<>
			<p>{words}</p>
			{children}
		</>
	);
}

function ResultCard({ children }: { children: ReactNode }) {
	return <ul className="rounded-xl border bg-card">{children}</ul>;
}
