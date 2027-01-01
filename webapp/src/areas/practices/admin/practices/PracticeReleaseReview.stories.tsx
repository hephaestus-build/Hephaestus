import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";
import { handOffWorkflow } from "@/areas/practices/admin/catalog/fixtures";
import { UnsavedPracticeDraft } from "@/areas/practices/admin/practice-editor/unsaved-practice-draft";

import { bundledGuidance, unthemedVisual } from "@/stories/practice-guidance-story-mock-data";
import { expectNoOverflowingElement } from "@/stories/reflow";

import { removedPackage } from "@/components/practice-vocabulary/practice-package-fixtures";
import { releaseBase as base, releaseProposal } from "./fixtures";
import { PracticeReleaseReview } from "./PracticeReleaseReview";

const proposal = releaseProposal({
	fields: [
		{
			field: "CRITERIA",
			changedLocally: true,
			suggestion: "CURRENT" as const,
			offeredChanged: true,
			conflict: true,
		},
		{
			field: "NAME",
			changedLocally: true,
			suggestion: "CURRENT" as const,
			offeredChanged: false,
			conflict: false,
		},
		{
			field: "COMMENT_AT_PLACE",
			changedLocally: false,
			suggestion: "OFFERED" as const,
			offeredChanged: true,
			conflict: false,
		},
	],
});

const meta = preview.meta({
	component: PracticeReleaseReview,
	args: {
		proposal,
		pending: null,
		declineNote:
			"Declining keeps your practice as it is until the catalog changes again. Reset to catalog stays available on the practice.",
		onDecide: fn(),
	},
	parameters: { layout: "padded" },
});

export const RemovesPackage = meta.story({
	args: {
		proposal: {
			...proposal,
			currentPackage: handOffWorkflow,
			offeredPackage: null,
			packageChanges: removedPackage,
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Accepting removes the workflow package from this practice"),
		).toBeVisible();
		await expect(canvas.getByText("workflow.ts")).toBeVisible();
	},
});

export const ConflictingUpdate = meta.story({
	play: async ({ args }) => {
		const accept = screen.getByRole("button", { name: "Accept selected fields" });
		await expect(accept).toBeDisabled();
		await expect(screen.getByText("Local edit")).toBeVisible();
		await expect(screen.getByText(/one more field/u)).toHaveAttribute("role", "status");
		await userEvent.click(
			within(
				screen.getByRole("radiogroup", { name: "Use a version for Review criteria" }),
			).getByRole("radio", { name: "Proposed" }),
		);
		await expect(accept).toBeEnabled();
		await expect(screen.queryByText(/more field/u)).toBeNull();
		await userEvent.click(accept);
		await expect(args.onDecide).toHaveBeenCalledWith({
			action: "accept",
			practiceSlug: args.proposal.practiceSlug,
			etag: args.proposal.etag,
			choices: {
				COMMENT_AT_PLACE: "OFFERED",
				CRITERIA: "OFFERED",
			},
			workflowChoice: "CURRENT",
		});
	},
});

export const CommentAtPlaceInWords = meta.story({
	play: async () => {
		await expect(screen.getByText("On the whole item")).toBeVisible();
		await expect(screen.getAllByText("At the relevant place").length).toBeGreaterThan(0);
		await expect(screen.queryByText(/commentAtPlace/u)).not.toBeInTheDocument();
	},
});

export const AdoptedVersionUnknown = meta.story({
	args: { proposal: { ...proposal, base: null } },
	play: async ({ args }) => {
		await expect(screen.getByText(/Choose a version for each changed field/u)).toBeVisible();
		await expect(screen.getAllByText("Not recorded").length).toBeGreaterThan(0);
		const accept = screen.getByRole("button", { name: "Accept selected fields" });
		const commentAtPlace = within(
			screen.getByRole("radiogroup", { name: "Use a version for Comment at a place" }),
		);
		await expect(commentAtPlace.getByRole("radio", { name: "Proposed" })).not.toBeChecked();
		await expect(commentAtPlace.getByRole("radio", { name: "Current" })).not.toBeChecked();
		await userEvent.click(
			within(
				screen.getByRole("radiogroup", { name: "Use a version for Review criteria" }),
			).getByRole("radio", { name: "Proposed" }),
		);
		await expect(accept).toBeDisabled();
		await userEvent.click(commentAtPlace.getByRole("radio", { name: "Current" }));
		await expect(accept).toBeEnabled();
		await expect(screen.queryByText(/more field/u)).toBeNull();
		await userEvent.click(accept);
		await expect(args.onDecide).toHaveBeenCalledWith({
			action: "accept",
			practiceSlug: args.proposal.practiceSlug,
			etag: args.proposal.etag,
			choices: {
				CRITERIA: "OFFERED",
				COMMENT_AT_PLACE: "CURRENT",
			},
			workflowChoice: "CURRENT",
		});
	},
});

const readyProposal = {
	...proposal,
	current: base,
	fields: proposal.fields
		.filter((field) => field.offeredChanged)
		.map((field) => ({
			...field,
			changedLocally: false,
			suggestion: "OFFERED" as const,
			conflict: false,
		})),
};

export const Accepting = meta.story({
	args: {
		proposal: readyProposal,
		pending: {
			action: "accept",
			practiceSlug: readyProposal.practiceSlug,
			etag: readyProposal.etag,
		},
	},
	play: async () => {
		await expect(
			screen.getByRole("button", { name: "Accepting selected fields…" }),
		).toHaveAttribute("aria-disabled", "true");
		await expect(screen.getByRole("button", { name: "Decline this update" })).toBeDisabled();
		for (const choice of screen.getAllByRole("radio")) {
			await expect(choice).toHaveAttribute("aria-disabled", "true");
		}
	},
});

/**
 * Accepting reloads the practice form around the review, so an unsaved draft there is discarded only
 * after the reader confirms. Without a draft, Accept acts at once.
 */
export const UnsavedDraft = meta.story({
	args: { proposal: readyProposal },
	decorators: [
		(Story) => (
			<UnsavedPracticeDraft value>
				<Story />
			</UnsavedPracticeDraft>
		),
	],
	play: async ({ args }) => {
		await userEvent.click(screen.getByRole("button", { name: "Accept selected fields" }));
		const confirmation = await screen.findByRole("alertdialog", {
			name: "Accept selected fields?",
		});
		await expect(args.onDecide).not.toHaveBeenCalled();
		await userEvent.click(
			within(confirmation).getByRole("button", { name: "Accept selected fields" }),
		);
		await expect(args.onDecide).toHaveBeenCalledWith({
			action: "accept",
			practiceSlug: args.proposal.practiceSlug,
			etag: args.proposal.etag,
			choices: {
				CRITERIA: "OFFERED",
				COMMENT_AT_PLACE: "OFFERED",
			},
			workflowChoice: "CURRENT",
		});
	},
});

export const Declining = meta.story({
	args: {
		proposal: readyProposal,
		pending: {
			action: "decline",
			practiceSlug: readyProposal.practiceSlug,
			etag: readyProposal.etag,
		},
	},
	play: async () => {
		await expect(screen.getByRole("button", { name: "Declining update…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(screen.getByRole("button", { name: "Accept selected fields" })).toBeDisabled();
		await expect(screen.getByText(/Reset to catalog stays available/u)).toBeVisible();
		for (const choice of screen.getAllByRole("radio")) {
			await expect(choice).toHaveAttribute("aria-disabled", "true");
		}
	},
});

export const NarrowComparison = meta.story({
	args: {
		proposal: {
			...proposal,
			fields: [
				{
					field: "CRITERIA",
					changedLocally: false,
					suggestion: "OFFERED" as const,
					offeredChanged: true,
					conflict: false,
				},
			],
		},
	},
	parameters: { chromatic: { viewports: [320, 930] } },
	render: (args) => (
		<section aria-label="Practice update panel" className="grid w-full max-w-160">
			<PracticeReleaseReview {...args} />
		</section>
	),
	play: async ({ canvas }) => {
		const panel = canvas.getByRole("region", { name: "Practice update panel" });
		await expect(panel.scrollWidth).toBeLessThanOrEqual(panel.clientWidth + 1);
		await expectNoOverflowingElement(panel);
		const accept = canvas.getByRole("button", { name: "Accept selected fields" });
		await expect(accept).toBeEnabled();
		const bounds = accept.getBoundingClientRect();
		const panelBounds = panel.getBoundingClientRect();
		await expect(bounds.left).toBeGreaterThanOrEqual(panelBounds.left);
		await expect(bounds.right).toBeLessThanOrEqual(panelBounds.right);
		await expect(
			document.elementFromPoint(bounds.left + bounds.width / 2, bounds.top + bounds.height / 2),
		).toBe(accept);
	},
});

/**
 * A visual or guide reads as the developer would see it, not as markup: each version's picture with
 * its description, and each guide's text with its figures.
 */
export const GuidanceUpdate = meta.story({
	args: {
		proposal: {
			...proposal,
			current: { ...base, guidance: { ...base.guidance, visual: unthemedVisual } },
			offered: {
				...base,
				guidance: {
					...base.guidance,
					visual: bundledGuidance.visual,
					guide: bundledGuidance.guide,
				},
			},
			fields: [
				{
					field: "GUIDANCE",
					changedLocally: true,
					suggestion: "CURRENT" as const,
					offeredChanged: true,
					conflict: true,
				},
			],
		},
	},
	play: async ({ args }) => {
		await expect(screen.getByRole("img", { name: unthemedVisual.alt })).toBeVisible();
		await expect(screen.getByRole("img", { name: bundledGuidance.visual.alt })).toBeVisible();
		// A picture's description wraps inside its column instead of running into the next one.
		const description = screen.getByText(bundledGuidance.visual.alt, { selector: "p" });
		await expect(description.scrollWidth).toBeLessThanOrEqual(description.clientWidth);
		await expect(screen.getByText(/^## How to do it/u)).toBeVisible();
		await expect(screen.queryByText(/<svg/u)).not.toBeInTheDocument();

		await userEvent.click(
			within(screen.getByRole("radiogroup", { name: "Use a version for Guidance" })).getByRole(
				"radio",
				{ name: "Current" },
			),
		);
		await userEvent.click(screen.getByRole("button", { name: "Accept selected fields" }));
		await expect(args.onDecide).toHaveBeenCalledWith({
			action: "accept",
			practiceSlug: args.proposal.practiceSlug,
			etag: args.proposal.etag,
			choices: { GUIDANCE: "CURRENT" },
			workflowChoice: "CURRENT",
		});
	},
});

export const PracticeScriptUpdate = meta.story({
	args: {
		proposal: {
			...proposal,
			current: base,
			offered: { ...base, script: "export default { models: {} };" },
			fields: [
				{
					field: "SCRIPT",
					changedLocally: false,
					suggestion: "OFFERED" as const,
					offeredChanged: true,
					conflict: false,
				},
			],
		},
	},
	play: async () => {
		await expect(screen.getByRole("heading", { name: "Practice script" })).toBeVisible();
		await expect(screen.getAllByText("Built-in").length).toBe(2);
	},
});

export const SavingPractice = meta.story({
	args: { disabled: true, proposal: readyProposal },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Accept selected fields" })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Decline this update" })).toBeDisabled();
	},
});

export const KeepCurrentWorkflow = meta.story({
	args: {
		proposal: {
			...readyProposal,
			currentPackage: handOffWorkflow,
			offeredPackage: null,
			packageChanges: removedPackage,
		},
	},
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("radio", { name: /Current · Issue handoff/u }));
		await expect(canvas.queryByText("workflow.ts")).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Accept selected fields" }));
		await expect(args.onDecide).toHaveBeenCalledWith({
			action: "accept",
			practiceSlug: args.proposal.practiceSlug,
			etag: args.proposal.etag,
			choices: { CRITERIA: "OFFERED", COMMENT_AT_PLACE: "OFFERED" },
			workflowChoice: "CURRENT",
		});
	},
});
