import { useState } from "react";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { story } from "#screenshot-story";
import type { EvidenceCitation } from "@/api/types.gen";
import { storyLineage } from "@/areas/reviews/admin/practice-reviews/lineage-fixtures";
import {
	callDetails,
	failedCall,
	reviewCall,
	reviewCalls,
} from "@/areas/reviews/admin/practice-reviews/review-call-fixtures";
import { ReviewCallDetail } from "@/areas/reviews/admin/practice-reviews/ReviewCallDetail";
import { ReviewLineageGraph } from "@/areas/reviews/admin/practice-reviews/ReviewLineageGraph";
import { FULL_TRACE_DISPLAY } from "@/areas/reviews/admin/practice-reviews/trace-display";
import { DELIVERY_FAMILY_DEFS } from "@/areas/reviews/vocabulary/delivery-family-defs";
import { reviewCallReason } from "@/areas/reviews/vocabulary/review-call-defs";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import {
	countReviewOutcomes,
	type OutcomeFilter,
} from "@/components/practice-vocabulary/review-outcome-counts";
import { REVIEW_PRACTICE_STATUS_DEFS } from "@/components/practice-vocabulary/review-status-defs";
import { ReviewPracticeRow } from "@/components/practice-vocabulary/ReviewPracticeRow";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemTitle,
} from "@/components/ui/item";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore, secondsAfter } from "@/stories/story-clock";
import { ReviewComparison, QuotedChanges } from "./ReviewComparison";
import { ReviewEvidenceSlot } from "./ReviewEvidenceSlot";
import {
	ReviewPage,
	type ListedReviewResult,
	type ReviewPageProps,
	type ReviewView,
} from "./ReviewPage";
import { ReviewTimeline } from "./ReviewTimeline";

const item = { ...story.work.paging, id: "219", removedAt: undefined };
const { practice, headline } = story.feedback.verify;
const ready = {
	status: "ready",
	item,
	createdAt: minutesBefore(35),
	reviewStatus: "COMPLETE",
	origin: "EVENT",
} as const;
const meta = preview.meta({
	component: ReviewPage,
	args: {
		back: (
			<PageBackLink render={<a href="/w/orbit/work/reviews" />}>
				Back to reviews of your work
			</PageBackLink>
		),
		work: <a href="/w/orbit/work/219" />,
		state: ready,
	},
	parameters: { chromatic: { viewports: [320, 390, 1440] } },
});

export const OwnResult = meta.story({
	args: {
		state: {
			...ready,
			outcomes: { met: 0, notMet: 1, couldNotDetermine: 0, doesNotApply: 0 },
		},
		practices: () => (
			<ItemGroup render={<ul />} variant="outline">
				<ReviewPracticeRow name={practice.name} version={4} state={{ outcome: "NOT_MET" }}>
					<p className="px-4 pb-3">{headline}</p>
				</ReviewPracticeRow>
			</ItemGroup>
		),
		feedback: <p>Hephaestus posted feedback on the work.</p>,
	},
});
export const WorkflowAndFeedback = meta.story({
	args: {
		practices: () => <p>Evidence from the change</p>,
		workflow: <p>The check read the pull request description.</p>,
		feedback: <p>Hephaestus posted feedback on the work.</p>,
		changes: <p>Two earlier reviews of this work</p>,
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("tab", { name: /^Timeline\b/u }));
		await expect(canvas.getByText("The check read the pull request description.")).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: /^Delivery\b/u }));
		await expect(canvas.getByText("Hephaestus posted feedback on the work.")).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: /^Changes\b/u }));
		await expect(canvas.getByText("Two earlier reviews of this work")).toBeVisible();
	},
});
export const Admin = meta.story({
	args: {
		practices: () => <p>Only Alex Rivera can read the results.</p>,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Only Alex Rivera can read the results.")).toBeVisible();
		await expect(canvas.queryByText(headline)).not.toBeInTheDocument();
	},
});
const findings = [
	[
		"Exercise the failure path",
		"The test covers a successful retry. Add a case where the server times out twice.",
		"NOT_MET",
	],
	[
		"State how to verify the change",
		"The description does not tell a reviewer how to reproduce a slow request.",
		"NOT_MET",
	],
	[
		"Describe what changed and why",
		"The description links a stalled request to the missing timeout.",
		"MET",
	],
	["Include tests with the change", "A test checks the retry delay.", "MET"],
	[
		"Respond to each review comment",
		"The reviewer’s question about the retry limit has an answer.",
		"MET",
	],
] as const;
const subjects = [
	"Alex Rivera",
	"Priya Nair",
	"Sam Lindqvist",
	"Jo Kim",
	"Nadia Aziz",
	"Eva Rossi",
	"Kai Meyer",
	"Leo Chan",
];
function exampleResults(count: number): ListedReviewResult[] {
	return Array.from({ length: count }, (_, index) => {
		const [practiceName, summary, outcome] = findings[index % findings.length] ?? findings[0];
		const person = subjects[Math.floor(index / findings.length)] ?? "Alex Rivera";
		return {
			id: String(index),
			practiceName,
			practiceSlug: practiceName,
			summary,
			outcome,
			context:
				count > findings.length
					? { subject: { kind: "person", id: person, name: person } }
					: undefined,
		};
	});
}
const timeout = {
	...item,
	id: "232",
	provider: "GITHUB",
	container: "orbit/client",
	label: "#232",
	title: "Set a client timeout for the retry policy",
};
function wholeReview(count: number, status: "COMPLETE" | "RUNNING" | "FAILED"): ReviewPageProps {
	const results = exampleResults(count);
	const failed = status === "FAILED";
	const running = status === "RUNNING";
	const steps = reviewCalls.slice(0, failed ? 2 : undefined);
	const previous = count === 40 ? "19 not met before, 16 now" : "3 not met before, 2 now";
	const last = steps.at(-1);
	const root = steps[0];
	if (root && last && (running || failed)) {
		steps[0] = {
			...root,
			label: "Check the change",
			state: failed ? "FAILED" : "RUNNING",
			failureReason: failed ? "NOT_CAPTURED" : null,
			endedAt: running ? null : last.endedAt,
		};
	}
	if (last && (failed || running)) {
		steps[steps.length - 1] = {
			...last,
			label: "Read the changed files",
			kind: "AGENT",
			state: failed ? "FAILED" : "RUNNING",
			failureReason: failed ? "NOT_CAPTURED" : null,
			endedAt: running ? null : last.endedAt,
		};
	}
	return {
		back: <PageBackLink render={<a href="/w/orbit/reviews" />}>All reviews</PageBackLink>,
		work: <a href="/w/orbit/work/232" />,
		state: {
			...ready,
			item: timeout,
			reviewStatus: status,
			createdAt: minutesBefore(30),
			startedBy: "Started by a new commit",
			reviewedVersion: "8c664fd",
			elapsed: { RUNNING: "30 min", COMPLETE: "1 min", FAILED: "44 s" }[status],
			files: "3 files",
			cost: failed ? undefined : "$0.08",
			outcomes: count ? countReviewOutcomes(results) : undefined,
			practiceProgress: running ? "2 of 5 practices finished" : undefined,
		},
		actions: failed ? <Button onClick={fn()}>Run again</Button> : undefined,
		failure: failed ? "The review stopped because it could not read the changed files." : undefined,
		summaries: {
			changes: status === "COMPLETE" ? previous : "Previous review available",
			feedback: {
				FAILED: "No feedback sent",
				RUNNING: "No delivery yet",
				COMPLETE: "1 posted on the pull request, 1 withheld",
			}[status],
			workflow: {
				FAILED: "Could not read the files",
				RUNNING: "Reading changed files · Median of 5 previous reviews here was 2 min",
				COMPLETE: `${steps.length} steps`,
			}[status],
		},
		results,
		defaultView: failed ? "workflow" : "evidence",
		practices: (_, id) => {
			const entry = results.find((row) => row.id === id);
			return entry ? (
				<ReviewEvidenceSlot
					work={timeout}
					summary={entry.summary ?? null}
					citations={[]}
					met={entry.outcome === "MET"}
				/>
			) : (
				<p className="text-sm">No results were recorded.</p>
			);
		},
		timeline: (
			<ReviewTimeline
				createdAt={minutesBefore(30)}
				calls={steps}
				selected={failed ? last?.id : undefined}
				onSelect={fn()}
			/>
		),
		workflow: failed ? (
			<p className="text-sm">The source was unavailable when the review requested the diff.</p>
		) : (
			<p>The review read the description, the changed files and the comments.</p>
		),
		feedback: (
			<p>
				{running || failed
					? "No feedback was delivered."
					: "The review posted a request for a timeout test on pull request #232."}
			</p>
		),
		changes: <p>The previous review read version 7bc21aa.</p>,
	};
}
const created = minutesBefore(30);
const atSecond = (seconds: number) => secondsAfter(created, seconds);
const completeResults = exampleResults(5).map((result) => ({
	...result,
	context: { subject: { kind: "person" as const, id: "223", name: "Alex Rivera" } },
}));
const quotes = [
	'test("retry succeeds", async () => {',
	"Run the client against the test server.",
	"Requests stalled when the server stopped responding. Stop after five seconds.",
	"expect(retryDelay(1)).toBe(100);",
	"The client retries twice before it gives up.",
];

function evidenceFor(id: string | undefined): EvidenceCitation[] {
	if (id === undefined) {
		return [];
	}
	const quote = quotes[Number(id)];
	if (quote === undefined) {
		return [];
	}
	const code = id === "0" || id === "3";
	const line = code ? 14 + Number(id) : null;
	const source = id === "4" ? "scm.pull-request.comments" : "scm.pull-request.core";
	return [
		{
			quote,
			sourceKind: code ? "scm.pull-request.diff" : source,
			startLine: line,
			endLine: line,
			side: code ? "NEW" : null,
			path: code ? "src/retry.test.ts" : null,
			sourcePath: null,
			commit: null,
			verification: null,
		},
	];
}
const calls = [
	reviewCall("Review the change", {
		kind: "WORKFLOW",
		id: "change",
		modelCalls: 1,
		inputTokens: 8200,
		outputTokens: 350,
		cost: { priced: true, costUsd: "0.03", includesUpperBound: false },
		endedAt: atSecond(58),
	}),
	reviewCall("Check tests", {
		kind: "WORKFLOW",
		id: "tests",
		modelCalls: 1,
		inputTokens: 8200,
		outputTokens: 350,
		cost: { priced: true, costUsd: "0.05", includesUpperBound: false },
		parentId: "change",
		askedAt: atSecond(5),
		startedAt: atSecond(6),
		endedAt: atSecond(53),
	}),
	reviewCall("Check retry coverage", {
		id: "coverage",
		parentId: "tests",
		practiceSlugs: [findings[0][0], findings[3][0]],
		askedAt: atSecond(7),
		startedAt: atSecond(12),
		endedAt: atSecond(51),
	}),
	reviewCall("Read the description and discussion", {
		id: "description",
		parentId: "change",
		practiceSlugs: [findings[1][0], findings[2][0], findings[4][0]],
		askedAt: atSecond(5),
		startedAt: atSecond(8),
		endedAt: atSecond(39),
	}),
];
function agentFor(id: string) {
	return id === "0" || id === "3" ? "coverage" : "description";
}
const completeReviewId = "10000000-0000-4000-8000-000000000232";
const completeLineage = storyLineage({
	root: { kind: "REVIEW", id: completeReviewId },
	item: timeout,
	reviews: [
		{
			id: completeReviewId,
			item: timeout,
			kind: "ITEM",
			origin: "EVENT",
			createdAt: created,
			completedAt: atSecond(60),
			status: "COMPLETE",
		},
	],
	results: completeResults.map((row) => ({
		result: {
			...row,
			item: timeout,
			reviewId: completeReviewId,
			capturedAt: atSecond(4),
			recordedAt: atSecond(55),
			currentness: "CURRENT",
			severity: null,
			unverifiableReason: null,
			summary: row.summary ?? null,
		},
	})),
	feedback: [
		{
			feedback: {
				id: "comment",
				destination: "ON_WORK",
				state: "DELIVERED",
				withdrawn: false,
				deliveredAt: atSecond(65),
			},
			basis: ["0"],
		},
		{
			feedback: {
				id: "repeat",
				destination: "ON_WORK",
				state: "WITHHELD",
				withdrawn: false,
				deliveredAt: null,
			},
			basis: ["1"],
		},
	],
});
function InteractiveReview(args: ReviewPageProps) {
	const [view, setView] = useState<ReviewView>(args.defaultView ?? "evidence");
	const [tab, setTab] = useState<"path" | "step">("path");
	const [step, setStep] = useState<string>();
	const [result, setResult] = useState<string>();
	const [outcome, setOutcome] = useState<OutcomeFilter>();
	const current = calls.find((call) => call.id === step);
	const matchingResults = completeResults.filter((entry) => agentFor(entry.id) === step);
	function selectResult(id: string | undefined) {
		setResult(id);
		setOutcome(undefined);
		setView("evidence");
	}
	function selectCall(id: string | undefined) {
		setStep(id);
		setTab(id === undefined ? "path" : "step");
		setView("workflow");
	}
	return (
		<ReviewPage
			{...args}
			view={view}
			onViewChange={setView}
			selectedResult={result}
			onResult={selectResult}
			results={completeResults.map((entry) => ({
				...entry,
				places: evidenceFor(entry.id).map((quote) => ({ ...quote, callId: agentFor(entry.id) })),
			}))}
			outcome={outcome}
			renderOutcome={(value) => (
				<a
					href={`?outcome=${value}`}
					onClick={(event) => {
						event.preventDefault();
						setOutcome(value === outcome ? undefined : value);
						setResult(undefined);
					}}
				/>
			)}
			practices={(_, id) => {
				const entry = completeResults.find((row) => row.id === id);
				if (!entry) {
					return null;
				}
				return (
					<div className="space-y-3">
						<h2 className="text-base font-semibold">{entry.practiceName}</h2>
						<ReviewEvidenceSlot
							work={timeout}
							citations={evidenceFor(id)}
							met={entry.outcome === "MET"}
							summary={entry.summary ?? null}
						/>
						<Button variant="outline" size="sm" onClick={() => selectCall(agentFor(entry.id))}>
							Agent call
						</Button>
					</div>
				);
			}}
			trace={
				<ReviewLineageGraph
					lineage={completeLineage}
					origin="EVENT"
					defaultDisplay={FULL_TRACE_DISPLAY}
					onOpen={(record) => {
						if (record.kind === "result") {
							selectResult(record.id);
						} else if (record.kind === "feedback") {
							setView("feedback");
						} else if (record.kind === "item") {
							setView("changes");
						} else {
							selectCall(undefined);
						}
					}}
				/>
			}
			timeline={
				<ReviewTimeline
					createdAt={created}
					firstStartedAt={atSecond(3)}
					completedAt={atSecond(60)}
					calls={calls}
					onSelect={selectCall}
					selected={step}
				/>
			}
			workflowTab={tab}
			onWorkflowTab={setTab}
			workflow={
				current && (
					<div className="space-y-3">
						<h2 className="text-base font-semibold">{current.phase}</h2>
						<ReviewCallDetail
							state={{
								status: "ready",
								call: {
									...callDetails(current),
									answer: matchingResults.map((entry) => ({
										practice: entry.practiceName,
										outcome: entry.outcome,
										reason: entry.summary,
									})),
								},
							}}
						/>
						{matchingResults.map((entry) => (
							<div key={entry.id}>
								<Button size="inline" variant="link" onClick={() => selectResult(entry.id)}>
									{entry.practiceName}
								</Button>
							</div>
						))}
					</div>
				)
			}
			feedback={
				<ItemGroup render={<ul />} variant="outline">
					<Item render={<li />} variant="row">
						<ItemContent>
							<ItemTitle>
								<StatusBadge def={DELIVERY_FAMILY_DEFS.DELIVERED} />
								Pull request #232
							</ItemTitle>
							<ItemDescription>Add a test for two consecutive timeouts.</ItemDescription>
						</ItemContent>
						<ItemActions>
							<Button
								aria-label="View result for retry coverage"
								variant="outline"
								size="sm"
								onClick={() => selectResult("0")}
							>
								View result
							</Button>
						</ItemActions>
					</Item>
					<Item render={<li />} variant="row">
						<ItemContent>
							<ItemTitle>
								<StatusBadge def={DELIVERY_FAMILY_DEFS.WITHHELD} />
								Pull request #232
							</ItemTitle>
							<ItemDescription>
								An earlier comment already asks how to reproduce a slow request.
							</ItemDescription>
						</ItemContent>
						<ItemActions>
							<Button variant="outline" size="sm" onClick={() => selectResult("1")}>
								View result
							</Button>
						</ItemActions>
					</Item>
				</ItemGroup>
			}
			changes={
				<ReviewComparison
					before={completeResults.map((row) => ({
						...row,
						id: `earlier-${row.id}`,
						outcome: row.id === "2" ? "NOT_MET" : row.outcome,
					}))}
					after={completeResults}
					renderQuotes={(before, after) => (
						<QuotedChanges
							before={evidenceFor(before?.replace("earlier-", "")).map((quote) =>
								before === "earlier-2" ? { ...quote, quote: "Update the client." } : quote,
							)}
							after={evidenceFor(after)}
						/>
					)}
				/>
			}
		/>
	);
}

const complete = wholeReview(5, "COMPLETE");
const normal = {
	...complete,
	state: {
		...ready,
		item: timeout,
		createdAt: created,
		reviewedVersion: "8c664fd",
		source: timeout.container,
		startedBy: "Started by a new commit",
		files: "3 files",
		cost: "$0.08",
		elapsed: "1 min",
		usage: { calls: 2, inputTokens: 16_400, outputTokens: 700 },
		outcomes: countReviewOutcomes(completeResults),
	},
	summaries: { ...complete.summaries, workflow: undefined },
};
export const Normal = meta.story({
	args: normal,
	render: (args) => <InteractiveReview {...args} />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Exercise the failure path/u }));
		await userEvent.click(canvas.getByRole("button", { name: "All results" }));
		await expect(canvas.getByRole("region", { name: "Results" })).toBeVisible();
	},
});
export const Changes = meta.story({
	args: { ...normal, defaultView: "changes" },
	render: (args) => <InteractiveReview {...args} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Now met")).toBeVisible();
		await expect(canvas.getByText("Quoted text changed")).toBeVisible();
	},
});
export const Trace = meta.story({
	args: { ...normal, defaultView: "trace" },
	render: (args) => <InteractiveReview {...args} />,
});
export const FollowEvidence = meta.story({
	args: normal,
	render: (args) => <InteractiveReview {...args} />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Exercise the failure path/u }));
		await userEvent.click(canvas.getByRole("button", { name: "Agent call" }));
		await expect(canvas.getByRole("tab", { name: "Timeline", selected: true })).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Delivery" }));
		await userEvent.click(canvas.getByRole("button", { name: "View result for retry coverage" }));
		await expect(canvas.getByLabelText("src/retry.test.ts:14")).toBeVisible();
	},
});
export const Running = meta.story({ args: wholeReview(2, "RUNNING") });

const undecided = {
	id: "delay",
	practiceSlug: "bound-delay",
	practiceName: "Limit the retry delay",
	outcome: "COULD_NOT_DETERMINE",
	summary: "The test checks the first delay. It leaves the maximum delay open.",
} satisfies ListedReviewResult;
const queue = { ...failedCall, label: "Read the retry queue", practiceSlugs: ["cancel-retries"] };
const practiceNames = {
	"cancel-retries": "Cancel retries after a timeout",
	[undecided.practiceSlug]: undecided.practiceName,
};
const checks = [
	callDetails(reviewCall("Check the change", { id: "workflow", kind: "WORKFLOW" })),
	callDetails(
		reviewCall("Read the test", { parentId: "workflow", practiceSlugs: [undecided.practiceSlug] }),
	),
	queue,
];

function PracticeDecisions(args: ReviewPageProps) {
	const [view, setView] = useState<ReviewView>("evidence");
	const [tab, setTab] = useState<"path" | "step">("path");
	const [step, setStep] = useState<string>();
	const selected = checks.find((call) => call.id === step);
	function openStep(id: string | undefined) {
		setStep(id);
		setTab(id === undefined ? "path" : "step");
		setView("workflow");
	}
	return (
		<ReviewPage
			{...args}
			view={view}
			onViewChange={setView}
			workflowTab={tab}
			onWorkflowTab={setTab}
			timeline={
				<ReviewTimeline
					createdAt={queue.askedAt}
					calls={checks}
					practiceNames={practiceNames}
					selected={step}
					onSelect={openStep}
				/>
			}
			workflow={selected && <ReviewCallDetail state={{ status: "ready", call: selected }} />}
			unanswered={
				<section aria-label="Practices without a result" className="space-y-3">
					<h2 className="text-base font-semibold">Practices without a result</h2>
					<ItemGroup render={<ul />} variant="outline">
						{queue.failure && (
							<Item render={<li />} variant="row">
								<ItemContent>
									<ItemTitle>{practiceNames["cancel-retries"]}</ItemTitle>
									<ItemDescription>
										{reviewCallReason(queue.failure.reason)} {queue.failure.message}{" "}
										<InlineLink
											href={`?view=workflow&workflowTab=step&step=${queue.id}`}
											onClick={(event) => {
												event.preventDefault();
												openStep(queue.id);
											}}
										>
											{queue.label}
										</InlineLink>
									</ItemDescription>
								</ItemContent>
								<ItemActions>
									<StatusBadge def={REVIEW_PRACTICE_STATUS_DEFS.FAILED} />
								</ItemActions>
							</Item>
						)}
						<Item render={<li />} variant="row">
							<ItemContent>
								<ItemTitle>Test the database migration</ItemTitle>
								<ItemDescription>No database migrations changed.</ItemDescription>
							</ItemContent>
							<ItemActions>
								<span className="text-sm text-muted-foreground">Skipped</span>
							</ItemActions>
						</Item>
					</ItemGroup>
				</section>
			}
		/>
	);
}

const partialReview = {
	state: {
		...ready,
		item: timeout,
		createdAt: queue.askedAt,
		reviewStatus: "PARTIAL",
		outcomes: countReviewOutcomes([undecided]),
	},
	work: <a href="/w/orbit/work/232" />,
	results: [undecided],
	practices: () => (
		<ReviewEvidenceSlot
			work={timeout}
			summary={undecided.summary}
			citations={[
				{
					commit: null,
					startLine: 14,
					endLine: 14,
					path: "src/retry.test.ts",
					side: "NEW",
					sourcePath: null,
					sourceKind: "scm.pull-request.diff",
					quote: "expect(delay(1)).toBe(100);",
					verification: null,
				},
			]}
		/>
	),
} satisfies Partial<ReviewPageProps>;

export const SkippedFailedAndUndecided = meta.story({
	args: partialReview,
	render: (args) => <PracticeDecisions {...args} />,
	play: async ({ canvas, userEvent }) => {
		const results = within(canvas.getByRole("region", { name: "Results" }));
		await expect(results.getAllByRole("listitem")).toHaveLength(1);
		const practices = within(canvas.getByRole("region", { name: "Practices without a result" }));
		await expect(practices.getByText("Skipped")).toBeVisible();
		await expect(practices.getByText("Failed")).toBeVisible();
		await expect(
			practices.getByText(/The call reached its time limit. The queue did not respond./u),
		).toBeVisible();
		await userEvent.click(results.getByRole("button", { name: /Could not determine/u }));
		await expect(canvas.getByLabelText("src/retry.test.ts:14")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "All results" }));
	},
});

export const FailedPracticeOnPhone = meta.story({
	args: partialReview,
	render: (args) => <PracticeDecisions {...args} />,
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: async ({ canvas, userEvent }) => {
		await expectNoPageOverflow();
		const link = canvas.getByRole("link", { name: "Read the retry queue" });
		await expect(link).toHaveAttribute("href", "?view=workflow&workflowTab=step&step=queue");
		await userEvent.click(link);
		await expect(canvas.getByRole("tab", { name: "Step", selected: true })).toBeVisible();
		await expect(canvas.getByText(/workflow\.ts:18:4/u)).toBeVisible();
		await expectNoPageOverflow();
		await userEvent.click(canvas.getByRole("tab", { name: "Path" }));
		await expect(canvas.getByRole("row", { name: /Read the retry queue · Failed/u })).toBeVisible();
	},
});

export const Failed = meta.story({
	args: wholeReview(0, "FAILED"),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: "Step" })).toBeVisible();
		await expect(
			canvas.getByRole("row", { name: /Read the changed files · Failed/u }),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "First failure" })).toBeNull();
	},
});
export const FailedOnPhone = meta.story({
	args: wholeReview(0, "FAILED"),
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("tab", { name: "Step" }));
		await expect(canvas.getByText(/source was unavailable/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Path" }));
		await expect(canvas.getByRole("treegrid", { name: "Review timeline" })).toBeVisible();
	},
});
export const FortyResults = meta.story({
	args: wholeReview(40, "COMPLETE"),
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByRole("button", { name: /Exercise the failure path.*8 not met/u }),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("radio", { name: "By person" }));
		await userEvent.click(canvas.getByRole("button", { name: /Alex Rivera.*5 results/u }));
		await expect(canvas.getByText("Exercise the failure path")).toBeVisible();
		await userEvent.click(canvas.getByRole("radio", { name: "By practice" }));
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Locked = meta.story({
	args: {
		state: { status: "locked" },
		admin: <p>Confirm with your passkey to see the admin tools.</p>,
	},
});
export const Unavailable = meta.story({
	args: { state: { status: "error", error: { status: 404 }, pending: false, onRetry: fn() } },
});

const calibration = fn();
const calibrationReview = "10000000-0000-4000-8000-000000000005";
export const RunAgainWith = meta.story({
	args: {
		actions: (
			<Button
				variant="outline"
				onClick={() => {
					calibration({
						to: "/w/$workspaceSlug/practices/calibration",
						params: { workspaceSlug: "orbit" },
						search: { reviewId: calibrationReview, practiceId: "17" },
					});
				}}
			>
				Run again with …
			</Button>
		),
		practices: () => (
			<ItemGroup render={<ul />} variant="outline">
				<ReviewPracticeRow name={practice.name} version={4} state={{ outcome: "NOT_MET" }}>
					<p className="px-4 pb-3">{headline}</p>
				</ReviewPracticeRow>
			</ItemGroup>
		),
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Run again with …" }));
		await expect(calibration).toHaveBeenCalledWith(
			expect.objectContaining({ search: { reviewId: calibrationReview, practiceId: "17" } }),
		);
	},
});
