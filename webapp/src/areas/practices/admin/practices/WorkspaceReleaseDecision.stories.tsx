import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { removedPackage } from "@/components/practice-vocabulary/practice-package-fixtures";
import { releaseProposal } from "./fixtures";
import { WorkspaceReleaseDecision, type WorkspaceReleaseActions } from "./WorkspaceReleaseDecision";

const offer = releaseProposal();
const choices = { CRITERIA: "CURRENT", LINE_NOTES: "OFFERED" } as const;
const key = JSON.stringify([
	offer.practiceSlug,
	offer.etag,
	{
		choices,
		workflowChoice: offer.workflowChoice,
		targets: [{ practiceSlug: offer.practiceSlug, expectedVersionId: offer.currentVersionId }],
		reset: false,
	},
	null,
]);
const decision = { onAccept: fn(), onPreview: fn() };
const withPreview = (state: NonNullable<WorkspaceReleaseActions["preview"]>["state"]) => ({
	...decision,
	preview: { key, state },
});
const meta = preview.meta({
	component: WorkspaceReleaseDecision,
	tags: ["autodocs"],
	args: { offer, choices, ready: true, pending: null, decision, onDecline: fn() },
});
export const Loading = meta.story({ args: { decision: withPreview({ status: "loading" }) } });
export const Refused = meta.story({
	args: {
		decision: withPreview({
			status: "error",
			error: { status: 422, detail: "This workflow needs another model." },
			pending: false,
			onRetry: fn(),
		}),
	},
});
export const Stale = meta.story({
	args: {
		decision: withPreview({
			status: "error",
			error: { status: 409, detail: "The practice changed. Check the latest version." },
			pending: false,
			onRetry: fn(),
		}),
	},
});
export const NoTargets = meta.story({
	args: { decision: withPreview({ status: "ready", proposal: { ...offer, targets: [] } }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Use selected changes" })).toBeDisabled();
	},
});
export const Mixed = meta.story({
	args: {
		decision: withPreview({
			status: "ready",
			proposal: {
				...offer,
				mixed: true,
				displacedEdits: ["CRITERIA"],
				targets: offer.targets.map((target) => ({
					...target,
					needsExpectation: true,
					testState: "NOT_TESTED",
				})),
			},
		}),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByText(/Saving the selected changes replaces your local edits in/u),
		).toBeVisible();
		const accept = canvas.getByRole("button", { name: "Use selected changes" });
		await expect(accept).toBeDisabled();
		await userEvent.click(canvas.getByRole("radio", { name: "No" }));
		await userEvent.type(
			canvas.getByRole("textbox", { name: /Reason for/u }),
			"The rule may be stricter.",
		);
		await userEvent.click(
			canvas.getByRole("checkbox", { name: "Use this combination without a test" }),
		);
		await userEvent.click(accept);
		await expect(decision.onAccept).toHaveBeenCalledOnce();
	},
});

export const KeepPackage = meta.story({
	args: { offer: { ...offer, packageChanges: removedPackage } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("workflow.ts")).toBeVisible();
		await userEvent.click(canvas.getByRole("radio", { name: /Current/u }));
		await expect(canvas.queryByText("workflow.ts")).toBeNull();
		await expect(canvas.getByRole("button", { name: "Use selected changes" })).toBeDisabled();
	},
});

export const Blocked = meta.story({
	args: {
		decision: withPreview({
			status: "ready",
			proposal: {
				...offer,
				targets: offer.targets.map((target) => ({
					...target,
					blockedReason: "This workflow cannot check the selected practice settings.",
				})),
			},
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/cannot check/u)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Use selected changes" })).toBeDisabled();
	},
});

export const UnchangedCheck = meta.story({
	args: {
		decision: withPreview({
			status: "ready",
			proposal: {
				...offer,
				checkChanged: false,
				targets: offer.targets.map((target) => ({ ...target, testState: "NOT_NEEDED" })),
			},
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/The check stays the same/u)).toBeVisible();
		await expect(canvas.queryByText("No test needed")).toBeNull();
	},
});
