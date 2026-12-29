import { ArrowRightIcon, CheckIcon, FlaskConicalIcon } from "lucide-react";
import { type ReactElement, type ReactNode, useId, useRef } from "react";
import { isVisibleReference } from "@/lib/item-reference";

import type { ResultDetail } from "@/api/types.gen";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { CurrentList, CurrentListItem } from "@/components/ui/current-list";
import { InlineLink } from "@/components/ui/inline-link";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { providerGrammar } from "@/integrations/items/grammar";
import { ItemReference } from "@/integrations/items/ItemReference";
import { PracticeFeedbackCard } from "@/integrations/items/PracticeFeedbackCard";
import { refText } from "@/integrations/items/sentence";
import { SourceLabel } from "@/integrations/items/SourceLabel";

import type { FeedbackExample } from "./feedback-example";

const grammar = providerGrammar({ kinds: [] });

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
	const focusStep = useFocusOnLeave(heading);
	const { reference } = example.work;
	const work = refText(reference, "number");

	return (
		<PageLayout width="reading">
			<PageHeader
				back={<PageBackLink render={leaveLink}>Leave the example</PageBackLink>}
				title="Example: from feedback to its evidence"
				description="See which lines prompted the feedback and how the author fixed the problem."
			/>
			<Alert role="region" aria-labelledby={titleId}>
				<FlaskConicalIcon aria-hidden />
				<AlertTitle id={titleId}>This is an example, not your work</AlertTitle>
				<AlertDescription>
					A made-up{" "}
					{isVisibleReference(reference) ? (
						<>
							{reference.noun.one} on <SourceLabel source={grammar.source(reference.origin)} />
						</>
					) : (
						"change"
					)}{" "}
					shows a fix for a web shop. Nothing you do here is sent.
				</AlertDescription>
			</Alert>
			<nav aria-label="Steps of the example">
				<CurrentList
					currentId={view}
					kind="step"
					render={<ol className="flex flex-col gap-1 sm:flex-row sm:gap-4" />}
				>
					{FEEDBACK_EXAMPLE_VIEWS.map((step, index) => (
						<CurrentListItem
							itemId={step}
							key={step}
							render={<li className="flex items-center gap-2 text-sm" />}
						>
							<span
								aria-hidden
								className="flex size-6 shrink-0 items-center justify-center rounded-full border text-xs tabular-nums"
							>
								{index < at ? <CheckIcon className="size-3.5" /> : index + 1}
							</span>
							{step === view ? (
								<span className="font-medium">{STEP_NAMES[step]}</span>
							) : (
								<InlineLink ref={focusStep} render={viewLink(step)}>
									{STEP_NAMES[step]}
								</InlineLink>
							)}
						</CurrentListItem>
					))}
				</CurrentList>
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
					<Button size="sm" render={leaveLink} className="ms-auto">
						Finish the example
					</Button>
				) : (
					<Button key={next} ref={focusStep} size="sm" render={viewLink(next)} className="ms-auto">
						Next: {STEP_NAMES[next]}
						<ArrowRightIcon aria-hidden className="rtl:rotate-180" />
					</Button>
				)}
			</div>
		</PageLayout>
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
	const work = <ItemReference to={example.work.reference} level="short" interactive={false} />;
	switch (view) {
		case "card": {
			return (
				<Lead
					words={
						<>
							Two reviews found missing tests in separate changes. One of those changes was {work}.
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
							The first review of{" "}
							<ItemReference to={example.work.reference} level="named" interactive={false} /> found
							a missing test. The cited lines show which case the author missed.
						</>
					}
				>
					<ResultCard>{renderObservation(example.found)}</ResultCard>
				</Lead>
			);
		}
		case "revision": {
			return (
				<Lead words={<>The next review of {work} cites the test the author added.</>}>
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
	return (
		<ul className="rounded-xl border bg-card">
			<li>{children}</li>
		</ul>
	);
}
