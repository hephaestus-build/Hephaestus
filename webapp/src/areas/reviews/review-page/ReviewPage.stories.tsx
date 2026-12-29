import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { story } from "#screenshot-story";
import { reviewSteps } from "@/areas/reviews/admin/practice-reviews/review-step-fixtures";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { countReviewOutcomes } from "@/components/practice-vocabulary/review-outcome-counts";
import { ReviewPracticeRow } from "@/components/practice-vocabulary/ReviewPracticeRow";
import { Button } from "@/components/ui/button";
import { ItemGroup } from "@/components/ui/item";
import { minutesBefore } from "@/stories/story-clock";
import { ReviewEvidenceSlot } from "./ReviewEvidenceSlot";
import { ReviewPage, type ListedReviewResult, type ReviewPageProps } from "./ReviewPage";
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
		await userEvent.click(canvas.getByRole("button", { name: /^Workflow\b/u }));
		await expect(canvas.getByText("The check read the pull request description.")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /^Feedback\b/u }));
		await expect(canvas.getByText("Hephaestus posted feedback on the work.")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /^Changes\b/u }));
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
	label: "#232",
	title: "Set a client timeout for the retry policy",
};
function wholeReview(count: number, status: "COMPLETE" | "RUNNING" | "FAILED"): ReviewPageProps {
	const results = exampleResults(count);
	const failed = status === "FAILED";
	const running = status === "RUNNING";
	const limits = { FAILED: 2, RUNNING: 3, COMPLETE: 4 };
	const steps = reviewSteps.slice(0, limits[status]);
	const previous = count === 40 ? "19 not met before, 16 now" : "3 not met before, 2 now";
	const last = steps.at(-1);
	const root = steps[0];
	if (root && last && (running || failed)) {
		steps[0] = {
			...root,
			label: "Check the change",
			state: failed ? "FAILED" : "RUNNING",
			reason: failed ? "SOURCE_UNAVAILABLE" : null,
			endedAt: running ? null : last.endedAt,
		};
	}
	if (last && (failed || running)) {
		steps[steps.length - 1] = {
			...last,
			label: "Read the changed files",
			kind: "READ",
			practice: null,
			state: failed ? "FAILED" : "RUNNING",
			reason: failed ? "SOURCE_UNAVAILABLE" : null,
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
			elapsed: { RUNNING: "30 min", COMPLETE: "1 min", FAILED: "2 s" }[status],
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
				steps={steps}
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
export const Normal = meta.story({
	args: wholeReview(5, "COMPLETE"),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Exercise the failure path/u }));
		await userEvent.click(canvas.getByRole("button", { name: "All results" }));
		await expect(canvas.getByRole("region", { name: "Results" })).toBeVisible();
	},
});
export const Running = meta.story({ args: wholeReview(2, "RUNNING") });
export const Failed = meta.story({
	args: wholeReview(0, "FAILED"),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("columnheader", { name: "Step" })).toBeVisible();
		await expect(canvas.getByText("1.5 s")).toBeVisible();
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
