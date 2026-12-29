import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { PracticeProposal, Trial } from "@/api/types.gen";
import { mockDefinitionOptions, mockScan } from "@/areas/practices/admin/practice-editor/fixtures";
import { definitionOf } from "@/mocks/fixtures/practice";
import { expectNoOverflowingElement } from "@/stories/reflow";

import { workflow } from "./workflow-fixtures";
import { WorkspacePracticeProposals } from "./WorkspacePracticeProposals";

const proposal: PracticeProposal = {
	etag: '"first"',
	slug: "explain-the-change",
	kind: "scm.pull_request",
	state: "ACTIVE",
	definition: definitionOf({ criteria: "Explain the risk." }),
	versionId: "505",
	versionNumber: 5,
	expectedVersionId: "501",
	trialState: "ANSWERED",
	ownTrialId: "trial",
};
const draft: PracticeProposal = {
	...proposal,
	state: "DRAFT",
	versionNumber: 1,
	expectedVersionId: "505",
	trialState: "NOT_TRIED",
	ownTrialId: undefined,
};
const answeredDraft: PracticeProposal = { ...draft, trialState: "ANSWERED", ownTrialId: "trial" };
/** One proposal, open, whose trials gave no outcome to show. */
const only = (row: PracticeProposal) => ({
	state: { status: "ready" as const, proposals: [row] },
	selected: row,
	result: undefined,
});
const failure = { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } as const;
const selectedWorkflow = {
	...workflow,
	practiceSlug: proposal.slug,
	previous: undefined,
	candidate: {
		kind: "published" as const,
		title: "Version 5",
		differences: [],
		targets: [
			{
				name: "Keep the change small",
				pin: { practiceSlug: proposal.slug, versionId: "505", expectedVersionId: "501" },
				before: "Version 1",
				after: "Version 5",
				needsExpectation: false,
				testState: "TESTED" as const,
			},
		],
		onUse: fn(),
	},
};
const meta = preview.meta({
	component: WorkspacePracticeProposals,
	args: {
		state: { status: "ready", proposals: [proposal] },
		selected: proposal,
		definitionOptions: mockDefinitionOptions,
		versions: { "501": { definition: definitionOf(), number: 1 } },
		result: {
			status: "ready",
			trial: {
				outcomeRemoved: false,
				outcome: {
					outcome: "MET",
					summary: "The description explains the risk.",
					explanation: "It identifies what can break.",
					problems: [],
					citations: [],
				},
			},
		},
		workflow: selectedWorkflow,
		dismissing: false,
		deleting: false,
		onSelect: fn(),

		onDismiss: fn(),
		onDelete: fn(),
		deletedFocusId: "review-drafts",
	},
});

export const ProposedChange = meta.story({
	play: async ({ canvas, args }) => {
		await expect(canvas.getByText("Your latest trial · Met")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Save draft" })).toBeNull();
		await expect(canvas.getByText("Tried, with an answer")).toBeVisible();
		await expect(canvas.getByText("Explain the risk.")).toBeVisible();
		await expect(canvas.getByText(definitionOf().criteria)).toBeVisible();
		const definition = canvas.getByRole("button", { name: "Complete definition" });
		await userEvent.click(definition);
		await expect(canvas.getByRole("button", { name: "Copy definition" })).toBeEnabled();
		await expect(canvas.getByText(/"criteria": "Explain the risk./u)).toBeVisible();
		await userEvent.click(definition);
		await expect(definition).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(canvas.getByRole("button", { name: "Use this version" }));
		await expect(selectedWorkflow.candidate.onUse).toHaveBeenCalledWith(
			selectedWorkflow.candidate.targets.map((row) => row.pin),
		);
		await userEvent.click(canvas.getByRole("button", { name: "Dismiss" }));
		await expect(args.onDismiss).toHaveBeenCalledWith(proposal);
	},
});
export const NewPracticeNotTried = meta.story({
	args: {
		...only({
			...draft,
			definition: {
				...draft.definition,
				scan: mockScan,
				appliesWhen: {
					anyOf: [{ hasItems: "scm.review-threads" }],
					otherwise: "There are no review threads.",
				},
			},
		}),
		versions: {},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not tried")).toBeVisible();
		await expect(
			canvas.getByText(/Opened Marked ready for review Draft status: Ready for review/u),
		).toBeVisible();
		await expect(canvas.getByText(/Repository files and history \(optional\)/u)).toBeVisible();
		await expect(canvas.getByText(/Has items in “Review threads”/u)).toBeVisible();
		await expect(canvas.getByText(/Item kind: File/u)).toBeVisible();
		await expect(canvas.queryByText("Practice script")).toBeNull();
		await expect(canvas.queryByText("Built-in")).toBeNull();
		await expect(canvas.getByText("Nobody has tried this on real work yet.")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Use this version" }));
		await expect(selectedWorkflow.candidate.onUse).toHaveBeenCalledOnce();
		await expect(canvas.queryByRole("button", { name: "Dismiss" })).not.toBeInTheDocument();
	},
});
export const DeleteDraft = meta.story({
	args: {
		state: { status: "ready", proposals: [draft] },
		selected: draft,
		versions: {},
		result: undefined,
	},
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Delete draft" }));
		const dialog = within(await screen.findByRole("alertdialog"));
		dialog.getByText(/You cannot undo this/u);
		await expect(args.onDelete).not.toHaveBeenCalled();
		await userEvent.click(dialog.getByRole("button", { name: "Delete draft" }));
		await expect(args.onDelete).toHaveBeenCalledWith(draft);
	},
});
export const NewPracticeTrialRunning = meta.story({
	args: { ...only({ ...draft, trialState: "RUNNING" }), versions: {} },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Trial running")).toBeVisible();
		await expect(
			canvas.getByText("A trial is running. No trial has given an answer yet."),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Use this version" })).toBeEnabled();
	},
});
export const NewPracticeNoAnswer = meta.story({
	args: { ...only({ ...draft, trialState: "NO_ANSWER" }), versions: {} },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Tried, no answer")).toBeVisible();
		await expect(
			canvas.getByText("This was tried on real work, but no trial gave an answer."),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Use this version" })).toBeEnabled();
	},
});
const partlyRead: Pick<Trial, "outcome" | "outcomeRemoved"> = {
	outcomeRemoved: false,
	outcome: {
		outcome: "NOT_MET",
		summary: "The board names no owner for the return.",
		explanation: "No note says who returns the cups.",
		problems: [],
		citations: [],
		notRead: "Hidden layers and images were not read.",
	},
};
/** The trial's capture left something out, so the outcome says what. */
export const TrialOfPartlyReadWork = meta.story({
	args: { result: { status: "ready", trial: partlyRead } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hidden layers and images were not read.")).toBeVisible();
	},
});
export const NewPracticeAnswered = meta.story({
	args: {
		state: { status: "ready", proposals: [answeredDraft] },
		selected: answeredDraft,
		versions: {},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Tried, with an answer")).toBeVisible();
		await expect(canvas.getByText("Your latest trial · Met")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Save draft" })).toBeNull();
	},
});
export const ChangeNotTried = meta.story({
	args: only({ ...proposal, trialState: "NOT_TRIED", ownTrialId: undefined }),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not tried")).toBeVisible();
		await expect(canvas.getByText("Nobody has tried this on real work yet.")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Use this version" })).toBeEnabled();
	},
});
export const ChangeTrialRunning = meta.story({
	args: only({ ...proposal, trialState: "RUNNING" }),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Trial running")).toBeVisible();
		await expect(canvas.queryByText(/Trial complete/u)).not.toBeInTheDocument();
	},
});
export const ChangeNoAnswer = meta.story({
	args: only({ ...proposal, trialState: "NO_ANSWER" }),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Tried, no answer")).toBeVisible();
		await expect(canvas.queryByText(/Trial complete/u)).not.toBeInTheDocument();
		await expect(canvas.getByRole("button", { name: "Use this version" })).toBeEnabled();
	},
});
export const EarlierVersion = meta.story({
	args: { versions: { "501": { definition: definitionOf(), number: 7 } } },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Earlier versions" }));
		await expect(canvas.getByRole("button", { name: "Use this version" })).toBeVisible();
	},
});
export const CurrentVersionChanged = meta.story({
	args: { versions: { "501": undefined } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: "Use this version" })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Dismiss" })).toBeEnabled();
	},
});
export const Empty = meta.story({ args: { state: { status: "ready", proposals: [] } } });
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ErrorReadingDrafts = meta.story({ args: { state: failure } });
export const LoadingOutcome = meta.story({ args: { result: { status: "loading" } } });
export const ErrorReadingOutcome = meta.story({ args: { result: failure } });
export const OutcomeRemoved = meta.story({
	args: { result: { status: "ready", trial: { outcomeRemoved: true } } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Trial complete. The outcome is no longer available."),
		).toBeVisible();
	},
});
export const TeamOutcomeWithheld = meta.story({
	args: {
		result: {
			status: "ready",
			trial: { outcomeRemoved: false, withheldReason: "RESULT_WITHHELD" },
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Trial complete. You can see the outcome for a team’s work only while you belong to that team and the team mentor is on.",
			),
		).toBeVisible();
		await expect(canvas.queryByText(/no longer available/u)).not.toBeInTheDocument();
	},
});
export const NoOutcome = meta.story({
	args: { result: { status: "ready", trial: { outcomeRemoved: false } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Trial complete. It has no outcome to show.")).toBeVisible();
	},
});
export const AnotherAdminRanTheTrial = meta.story({
	args: { result: undefined },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Trial complete. Another admin ran it, so you cannot see the outcome."),
		).toBeVisible();
	},
});
export const Saving = meta.story({ args: { workflow: { ...selectedWorkflow, pending: true } } });
export const LoadingWorkflow = meta.story({ args: { workflow: { status: "loading" } } });
export const WorkflowError = meta.story({ args: { workflow: failure } });
export const Dismissing = meta.story({
	args: { dismissing: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Dismissing…" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Use this version" })).toBeDisabled();
	},
});
export const ConfirmingDeletion = meta.story({
	args: DeleteDraft.input.args,
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Delete draft" }));
		const dialog = await screen.findByRole("alertdialog", {
			name: "Delete the draft “Keep the change reviewable”?",
		});
		within(dialog).getByText(/all its versions and trials/u);
	},
});
export const DeletingDraft = meta.story({
	args: { ...DeleteDraft.input.args, deleting: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Deleting…" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Use this version" })).toBeDisabled();
	},
});
export const NarrowViewport = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		await expectNoOverflowingElement(canvasElement);
	},
});
