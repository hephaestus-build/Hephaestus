import { useState } from "react";
import { expect, fn, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow } from "@/stories/reflow";

import { AskTeamQuestionForm } from "./AskTeamQuestionForm";
import { ACTED_ON_RECORD } from "./decision-fixtures";
import {
	CHOICE_MESSAGE,
	DISCUSSION,
	LATER_REVIEW_THREAD,
	QUESTION,
	REVIEW_THREAD,
	UNAVAILABLE_REVIEW_THREAD,
	YOU,
} from "./fixtures";
import { ProblemDecisionAction } from "./ProblemDecisionAction";
import {
	type ProjectObservation,
	ProjectReviewPage,
	type ProjectReviewPageProps,
	type ProjectReviewState,
	DISCUSSION_HEADING_ID,
	REVIEW_HEADING_ID,
} from "./ProjectReviewPage";
import { type RecordDecisionError, RecordTeamDecisionForm } from "./RecordTeamDecisionForm";
import { TakeBackTeamQuestion } from "./TakeBackTeamQuestion";
import type { TeamMemberWords } from "./team-place-entries";
import { TeamDecisionList } from "./TeamDecisionList";
import { WithdrawTeamVersion } from "./WithdrawTeamVersion";

const OBSERVATIONS: ProjectObservation[] = [
	{
		id: "o1000000-0000-4000-8000-000000000001",
		practiceName: "Name the people the journey serves",
		summary: "The map names its persona but not the second user group from the brief.",
		withheld: false,
		notRead: "Hidden layers and images were not read.",
		problems: [
			{
				id: "p1000000-0000-4000-8000-000000000001",
				summary: "The caregiver from the brief has no lane.",
			},
		],
		// One place in one version, and one in another: the places of one observation need not share a version.
		citations: [
			{
				observationId: "o1000000-0000-4000-8000-000000000001",
				available: true,
				anchor: {
					versionId: "v1000000-0000-4000-8000-000000000002",
					versionSequence: 2,
					snapshotId: "s1000000-0000-4000-8000-000000000001",
					elementId: "e1000000-0000-4000-8000-000000000001",
					label: "Journey lanes",
				},
			},
			{
				observationId: "o1000000-0000-4000-8000-000000000001",
				available: true,
				anchor: {
					versionId: "v1000000-0000-4000-8000-000000000001",
					versionSequence: 1,
					snapshotId: "s1000000-0000-4000-8000-000000000002",
					elementId: "e1000000-0000-4000-8000-000000000001",
					label: "Journey lanes",
				},
			},
		],
	},
	{
		id: "o1000000-0000-4000-8000-000000000002",
		practiceName: "Back each pain point with evidence",
		summary: "Every pain point cites an interview note.",
		withheld: false,
		notRead: null,
		problems: [],
		citations: [
			{
				observationId: "o1000000-0000-4000-8000-000000000002",
				available: true,
				anchor: {
					versionId: "v1000000-0000-4000-8000-000000000002",
					versionSequence: 2,
					snapshotId: "s1000000-0000-4000-8000-000000000003",
					elementId: "e1000000-0000-4000-8000-000000000002",
					label: "Pain points",
				},
			},
		],
	},
	{
		id: "o1000000-0000-4000-8000-000000000003",
		practiceName: "Keep the journey map readable",
		summary: "The map has no places to cite.",
		withheld: false,
		notRead: null,
		problems: [],
		citations: [],
	},
];

const WITHOUT_SUMMARY = {
	id: "o1000000-0000-4000-8000-000000000005",
	practiceName: "Keep the journey map readable",
	summary: null,
	withheld: false,
	notRead: null,
	problems: [],
	citations: [],
};

const READY: ProjectReviewState = {
	status: "ready",
	review: LATER_REVIEW_THREAD,
	observations: { status: "ready", observations: OBSERVATIONS },
	discussion: { status: "ready", entries: DISCUSSION },
	coverageLink: <a href="#coverage" />,
	// Version 2 has an earlier review in the history, so the page compares the two.
	comparison: {
		status: "ready",
		kind: "changes",
		partial: false,
		changes: [
			{
				id: "p1000000-0000-4000-8000-000000000001",
				practiceName: "Name the people the journey serves",
				summary: "The caregiver from the brief has no lane.",
				state: "NEW",
			},
			{
				id: "p1000000-0000-4000-8000-000000000009",
				practiceName: "Name the people the journey serves",
				summary: "The second persona has no name.",
				state: "ABSENT",
			},
		],
	},
};

const WITHDRAW = (
	<WithdrawTeamVersion versionNumber={2} onWithdraw={fn()} headingId={REVIEW_HEADING_ID} />
);

const meta = preview.meta({
	component: ProjectReviewPage,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	tags: ["page"],
	args: {
		state: READY,
		reviews: { status: "ready", threads: [LATER_REVIEW_THREAD, REVIEW_THREAD] },
		anchorLink: ({ elementId }) => <a href={`#${elementId}`} />,
		reviewLink: (thread) => <a href={`#${thread.reviewId}`} />,
		teamLink: <a href="#team" />,
	},
});

/** The newest review shows its observations as text, with the other reviews beside it. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "\u2068Journey map\u2069, version 2" }),
		).toBeVisible();
		await expect(
			canvas.getByText("The caregiver from the brief has no lane.", { selector: "li li > span" }),
		).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: "See what this review covered" }),
		).toHaveAttribute("href", "#coverage");
		await expect(canvas.queryByText(/\b(?:Met|Not met|Critical|Major)\b|agreed/u)).toBeNull();
	},
});

/**
 * The discussion lists the members' messages and Hephaestus's, oldest first. A member who left keeps their name, a
 * deleted message is one fixed line, and a message that rests on something gone shows no content.
 */
export const Discussion = meta.story({
	play: async ({ canvas }) => {
		const discussion = canvas.getByRole("region", { name: "Discussion" });
		await expect(
			// Only the messages: a message's own citations and sources are lists too.
			[...discussion.querySelectorAll(":scope > div > [role=list] > [role=listitem]")].map(
				(item) => item.textContent,
			),
		).toStrictEqual([
			expect.stringContaining("The review found two needs"),
			expect.stringContaining("Which user need should we take"),
			expect.stringContaining("The review found two needs"),
			expect.stringContaining("Grace Hopper"),
			"This message was removed",
			expect.stringContaining("This message is hidden because something it rests on"),
		]);
		await expect(within(discussion).queryByText("Former member")).toBeNull();
	},
});

/** The review has no discussion yet: no thread and no message, which is no error. */
export const DiscussionEmpty = meta.story({
	args: { state: { ...READY, discussion: { status: "ready", entries: [] } } },
	play: async ({ canvas }) => {
		const discussion = canvas.getByRole("region", { name: "Discussion" });
		await expect(discussion).toHaveTextContent("No messages in this review yet.");
		await expect(within(discussion).queryByRole("listitem")).toBeNull();
	},
});

/** The review loaded, and its discussion is still loading. */
export const DiscussionLoading = meta.story({
	args: { state: { ...READY, discussion: { status: "loading" } } },
	play: async ({ canvas }) => {
		const discussion = canvas.getByRole("region", { name: "Discussion" });
		await expect(within(discussion).queryByRole("listitem")).toBeNull();
		await expect(
			canvas.getByText("The caregiver from the brief has no lane.", { selector: "li li > span" }),
		).toBeVisible();
	},
});

/** The discussion failed to load: the observations stay. */
export const DiscussionError = meta.story({
	args: {
		state: {
			...READY,
			discussion: {
				status: "error",
				error: new globalThis.Error("Network error"),
				pending: false,
				onRetry: fn(),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The discussion could not load")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Observations" })).toBeVisible();
	},
});

export const WithheldObservation = meta.story({
	args: {
		state: {
			...READY,
			observations: {
				status: "ready",
				observations: [{ ...WITHOUT_SUMMARY, withheld: true }],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("This observation is withheld because its sources may not be used here."),
		).toBeVisible();
	},
});

export const ObservationWithoutSummary = meta.story({
	args: {
		state: { ...READY, observations: { status: "ready", observations: [WITHOUT_SUMMARY] } },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This observation has no summary.")).toBeVisible();
		await expect(canvas.queryByText(/withheld/u)).toBeNull();
	},
});

/** An observation names the places it cites, one for each version, and one with no places shows none. */
export const CitedPlaces = meta.story({
	play: async ({ canvas }) => {
		const observations = canvas.getByRole("region", { name: "Observations" });
		const groups = within(observations).getAllByRole("group", { name: "Cited in the work" });
		// Each label sits in its own <bdi>, so each place is read from its item, not matched as one text node.
		await expect(
			groups.map((group) =>
				within(group)
					.getAllByRole("listitem")
					.map((item) => item.textContent),
			),
		).toStrictEqual([
			["Journey lanes in version 2", "Journey lanes in version 1"],
			["Pain points in version 2"],
		]);
	},
});

/** A cited place that is no longer available says so, shows nothing of what it was, and opens nothing. */
export const CitedPlaceUnavailable = meta.story({
	args: {
		state: {
			...READY,
			observations: {
				status: "ready",
				observations: [
					{
						id: "o1000000-0000-4000-8000-000000000004",
						practiceName: "Back each pain point with evidence",
						summary: "Every pain point cites an interview note.",
						withheld: false,
						notRead: null,
						problems: [],
						citations: [
							{ observationId: "o1000000-0000-4000-8000-000000000004", available: false },
						],
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		const observations = canvas.getByRole("region", { name: "Observations" });
		const places = within(observations).getByRole("group", { name: "Cited in the work" });
		await expect(places).toHaveTextContent("No longer available");
		await expect(within(places).queryByRole("link")).toBeNull();
	},
});

/** A review whose version is no longer available shows no observations and does not say why. */
export const VersionUnavailable = meta.story({
	args: {
		state: { ...READY, review: UNAVAILABLE_REVIEW_THREAD },
		reviews: { status: "ready", threads: [LATER_REVIEW_THREAD, UNAVAILABLE_REVIEW_THREAD] },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Version 1" })).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Observations" })).toBeNull();
		await expect(
			canvas.queryByRole("heading", { name: "What changed since the last review" }),
		).toBeNull();
	},
});

/** The work that the review read ended after the page loaded the review. */
export const EvidenceGone = meta.story({
	args: { state: { ...READY, observations: { status: "gone" } }, withdraw: WITHDRAW },
	play: async ({ canvas }) => {
		const observations = canvas.getByRole("region", { name: "Observations" });
		await expect(observations).toHaveTextContent("Evidence no longer available");
		await expect(canvas.queryByRole("button", { name: "Withdraw this version" })).toBeNull();
	},
});

export const Empty = meta.story({
	args: {
		state: {
			...READY,
			observations: { status: "ready", observations: [] },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This review recorded no observations.")).toBeVisible();
	},
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { withdraw: WITHDRAW },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2, name: "Project reviews" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" }, reviews: { status: "loading", rows: 3 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Project review" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Back to the team" })).toBeVisible();
	},
});

/** The review loaded, and its observations are still loading. The comparison loads on its own, so it shows its changes. */
export const SectionsLoading = meta.story({
	args: {
		state: { ...READY, observations: { status: "loading" } },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "\u2068Journey map\u2069, version 2" }),
		).toBeVisible();
		const observations = canvas.getByRole("region", { name: "Observations" });
		await expect(within(observations).queryByRole("listitem")).toBeNull();
		await expect(observations).not.toHaveTextContent(/caregiver/u);
		const comparison = canvas.getByRole("region", { name: "What changed since the last review" });
		await expect(comparison).toHaveTextContent("The caregiver from the brief has no lane.");
	},
});

export const Error = meta.story({
	args: {
		state: {
			status: "error",
			error: new globalThis.Error("Network error"),
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This review could not load")).toBeVisible();
	},
});

/** The review loaded, and one of its sections failed: the rest of the page stays. */
export const SectionError = meta.story({
	args: {
		state: {
			...READY,
			observations: {
				status: "error",
				error: new globalThis.Error("Network error"),
				pending: false,
				onRetry: fn(),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Observations could not load")).toBeVisible();
	},
});

const DECISION_PROBLEM_ID = "p1000000-0000-4000-8000-000000000001";

/** The team's decisions below the observations, and a button on each problem that opens the form to record one. */
export const WithDecisions = meta.story({
	args: {
		decisions: (
			<TeamDecisionList
				state={{
					status: "ready",
					records: [{ ...ACTED_ON_RECORD, problemId: DECISION_PROBLEM_ID }],
				}}
			/>
		),
		problemDecision: (problem) => (
			<ProblemDecisionAction
				hasDecision={problem.id === DECISION_PROBLEM_ID}
				open={false}
				onOpenChange={fn()}
			>
				{null}
			</ProblemDecisionAction>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Team decisions" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Record a new decision" })).toBeVisible();
	},
});

/** A review whose content is gone shows no decisions and no way to record one. */
export const UnavailableHasNoDecisions = meta.story({
	args: {
		state: { ...READY, review: UNAVAILABLE_REVIEW_THREAD },
		decisions: <TeamDecisionList state={{ status: "ready", records: [ACTED_ON_RECORD] }} />,
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { name: "Team decisions" })).toBeNull();
	},
});

/** A member can withdraw the version that the review read, for the whole team. */
export const WithWithdraw = meta.story({
	args: { withdraw: WITHDRAW },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Withdraw this version" })).toBeVisible();
	},
});

/** A version that has ended cannot be withdrawn again. The page claims no observations and no empty review. */
export const UnavailableHasNoWithdraw = meta.story({
	args: {
		state: { ...READY, review: UNAVAILABLE_REVIEW_THREAD },
		reviews: { status: "ready", threads: [LATER_REVIEW_THREAD, UNAVAILABLE_REVIEW_THREAD] },
		withdraw: WITHDRAW,
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Withdraw this version" })).toBeNull();
		await expect(
			canvas.getByText(/Evidence no longer available\. The observations/u),
		).toBeVisible();
		await expect(canvas.queryByText("This review recorded no observations.")).toBeNull();
	},
});

const OWN_WAITING_QUESTION = {
	...QUESTION,
	id: "a1000000-0000-4000-8000-000000000020",
	author: YOU,
	text: "Should we test the caregiver lane before the next version?",
	answerState: "WAITING",
} satisfies TeamMemberWords;

const NOT_ANSWERED_QUESTION = {
	...QUESTION,
	id: "a1000000-0000-4000-8000-000000000021",
	text: "Which interview should we read again?",
	answerState: "NOT_ANSWERED",
} satisfies TeamMemberWords;

/**
 * A question says where Hephaestus's answer stands, the reader can take back their own question, and the form to ask
 * comes after the messages.
 */
export const WithQuestions = meta.story({
	args: {
		state: {
			...READY,
			discussion: {
				status: "ready",
				entries: [
					...DISCUSSION,
					{ kind: "MEMBER", message: NOT_ANSWERED_QUESTION },
					{ kind: "MEMBER", message: OWN_WAITING_QUESTION },
				],
			},
		},
		askQuestion: <AskTeamQuestionForm text="" onTextChange={fn()} onAsk={fn()} />,
		memberMessageAction: (message) =>
			message.author.you ? (
				<TakeBackTeamQuestion onTakeBack={fn()} headingId={DISCUSSION_HEADING_ID} />
			) : null,
	},
	play: async ({ canvas }) => {
		const discussion = canvas.getByRole("region", { name: "Discussion" });
		await expect(
			within(discussion).getByText("Hephaestus did not answer this question."),
		).toBeVisible();
		await expect(within(discussion).getByText(/Hephaestus has not answered yet/u)).toBeVisible();
		await expect(within(discussion).getAllByRole("button", { name: "Take back" })).toHaveLength(1);
		await expect(within(discussion).getByRole("textbox", { name: "Your question" })).toBeVisible();
	},
});

/** The options of a choice, not its cited places. */
const optionsOf = (choice: HTMLElement) => choice.querySelectorAll(":scope > ul > li");

const WITH_CHOICE: ProjectReviewState = {
	...READY,
	discussion: {
		status: "ready",
		entries: [{ kind: "MENTOR", message: CHOICE_MESSAGE }, ...DISCUSSION],
	},
};

/** A post without a choice shows none: the options and their button appear only where the server sent a choice. */
export const WithoutChoice = meta.story({
	args: { choiceAction: () => () => undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("region", { name: "A choice for the team" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Record a decision" })).toBeNull();
	},
});

/**
 * Stands in for the route: a press on the choice opens the form of the choice's problem, under that problem. The note
 * is empty, so no option fills it.
 */
function PageWithChoiceForm({
	recordError,
	...args
}: ProjectReviewPageProps & { recordError?: RecordDecisionError }) {
	const [open, setOpen] = useState(false);
	return (
		<ProjectReviewPage
			{...args}
			choiceAction={() => (open ? "resume" : () => setOpen(true))}
			problemDecision={(problem) => (
				<ProblemDecisionAction hasDecision={false} open={open} onOpenChange={setOpen}>
					<RecordTeamDecisionForm
						problemSummary={problem.summary}
						teamName="Journey"
						draft={{ state: "OPEN", note: "" }}
						onDraftChange={fn()}
						onRecord={fn()}
						prompt
						recordError={recordError}
					/>
				</ProblemDecisionAction>
			)}
		/>
	);
}

/**
 * The mentor's post offers the team a choice, under the post. The options are proposals: the button opens the
 * problem's form with the prompt and an empty note, and records nothing.
 */
export const WithChoice = meta.story({
	args: { state: WITH_CHOICE },
	render: (args) => <PageWithChoiceForm {...args} />,
	play: async ({ canvas, userEvent }) => {
		const choice = canvas.getByRole("region", { name: "A choice for the team" });
		await expect(optionsOf(choice)).toHaveLength(2);
		await expect(
			within(choice).getByText("Verify the current step-free route to the return point."),
		).toBeVisible();
		await expect(within(choice).getByRole("group", { name: "Cited in the work" })).toBeVisible();
		await expect(canvas.queryByRole("form", { name: "Record a team decision" })).toBeNull();

		await userEvent.click(within(choice).getByRole("button", { name: "Record a decision" }));

		const form = await canvas.findByRole("form", { name: "Record a team decision" });
		await waitFor(async () =>
			expect(
				canvas.getByText("The caregiver from the brief has no lane.", { selector: "li li > span" }),
			).toHaveFocus(),
		);
		const note = within(form).getByRole("textbox", { name: "Note" });
		await expect(note).toHaveValue("");
		await expect(note).toHaveAttribute("placeholder", expect.stringContaining("What will you try"));
		await expect(within(choice).queryByRole("form")).toBeNull();
	},
});

/**
 * The page has no form for the choice's problem, so the choice shows its options and no button. The route decides
 * that: it covers a problem that the review does not list, one whose decisions the server will not show, and one
 * whose decisions are not read yet.
 */
export const ChoiceWithoutForm = meta.story({
	args: { state: WITH_CHOICE, choiceAction: () => undefined },
	play: async ({ canvas }) => {
		const choice = canvas.getByRole("region", { name: "A choice for the team" });
		await expect(optionsOf(choice)).toHaveLength(2);
		await expect(canvas.queryByRole("button", { name: "Record a decision" })).toBeNull();
	},
});

/**
 * The form that a choice opened, after a Record that the server refused: the choice stays on the page with its
 * options, and the form under the problem says why nothing was recorded.
 */
export const ChoiceDecisionRefused = meta.story({
	args: { state: WITH_CHOICE },
	render: (args) => <PageWithChoiceForm {...args} recordError="SUPERSEDED" />,
	play: async ({ canvas, userEvent }) => {
		const choice = canvas.getByRole("region", { name: "A choice for the team" });
		await userEvent.click(within(choice).getByRole("button", { name: "Record a decision" }));

		const form = await canvas.findByRole("form", { name: "Record a team decision" });
		await expect(
			within(form).getByText(
				"Someone recorded a newer decision. Check it, then record yours again.",
			),
		).toBeVisible();
		await expect(optionsOf(choice)).toHaveLength(2);
		await expect(form.closest("li")).toHaveTextContent("The caregiver from the brief has no lane.");
	},
});
