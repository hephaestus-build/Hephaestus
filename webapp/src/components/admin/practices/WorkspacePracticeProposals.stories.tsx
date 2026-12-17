import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import type { PracticeProposal } from "@/api/types.gen";
import { definitionOf } from "@/components/admin/practice-editor/fixtures";
import { expectNoOverflowingElement } from "@/stories/reflow";

import { WorkspacePracticeProposals } from "./WorkspacePracticeProposals";

const proposal: PracticeProposal = {
	slug: "explain-the-change",
	state: "ACTIVE",
	definition: definitionOf({ criteria: "Explain the risk." }),
	versionId: "505",
	versionNumber: 5,
	expectedVersionId: "501",
	tried: true,
	ownTrialId: "trial",
};
const draft: PracticeProposal = {
	...proposal,
	state: "DRAFT",
	versionNumber: 1,
	expectedVersionId: "505",
	tried: false,
	ownTrialId: undefined,
};
const failure = { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } as const;
const meta = preview.meta({
	component: WorkspacePracticeProposals,
	tags: ["autodocs"],
	args: {
		state: { status: "ready", proposals: [proposal] },
		selected: proposal,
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
		pending: false,
		onSelect: fn(),
		onPublish: fn(),
	},
});

export const ProposedChange = meta.story({
	play: async ({ canvas, args }) => {
		await expect(canvas.getByText("Your latest trial · Met")).toBeVisible();
		await expect(canvas.getByText("Explain the risk.")).toBeVisible();
		await expect(canvas.getByText(definitionOf().criteria)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Make current" }));
		await expect(args.onPublish).toHaveBeenCalledWith(proposal);
	},
});
export const NoTrial = meta.story({
	args: {
		state: { status: "ready", proposals: [draft] },
		selected: draft,
		versions: {},
		result: undefined,
	},
	play: async ({ canvas, args }) => {
		await expect(canvas.getByText("No finished trial for this version.")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Put in use" }));
		await expect(args.onPublish).toHaveBeenCalledWith(draft);
	},
});
export const EarlierVersion = meta.story({
	args: { versions: { "501": { definition: definitionOf(), number: 7 } } },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByText("Earlier versions"));
		await expect(canvas.getByRole("button", { name: "Restore this definition" })).toBeVisible();
	},
});
export const CurrentVersionChanged = meta.story({
	args: { versions: { "501": undefined } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Make current" })).toBeDisabled();
	},
});
export const Empty = meta.story({ args: { state: { status: "ready", proposals: [] } } });
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ErrorReadingDrafts = meta.story({ args: { state: failure } });
export const LoadingOutcome = meta.story({ args: { result: { status: "loading" } } });
export const ErrorReadingOutcome = meta.story({ args: { result: failure } });
export const OutcomeRemoved = meta.story({
	args: { result: { status: "ready", trial: { outcomeRemoved: true } } },
});
export const AnotherAdminRanTheTrial = meta.story({ args: { result: undefined } });
export const Saving = meta.story({ args: { pending: true } });
export const NarrowViewport = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		await expectNoOverflowingElement(canvasElement);
	},
});
