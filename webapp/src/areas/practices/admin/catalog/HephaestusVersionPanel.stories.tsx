import { expect, fn, userEvent, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { mockMergeReviewFields, mockPracticeDefinitionOptions } from "@/mocks/fixtures/practice";
import { expectPendingKeepsFocus, standInRequest } from "@/stories/confirm-by-keyboard";
import { bundledGuidance } from "@/stories/practice-guidance-story-mock-data";
import { expectNoOverflowingElement } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import type { CatalogEntryStatus } from "./catalog-entry-state";
import { catalogPracticeDefinition, handOffWorkflow } from "./fixtures";
import { groupVersionFields, practiceVersionFields } from "./hephaestus-version-fields";
import { HephaestusVersionPanel } from "./HephaestusVersionPanel";

function shippedPractice(...overrides: Parameters<typeof catalogPracticeDefinition>) {
	return practiceVersionFields(
		catalogPracticeDefinition(...overrides),
		"scm.pull_request",
		mockPracticeDefinitionOptions,
	);
}

const status = (overrides: Partial<CatalogEntryStatus> = {}): CatalogEntryStatus => ({
	state: "FROM_HEPHAESTUS",
	changeKind: "NONE",
	excluded: false,
	...overrides,
});

const shipped = shippedPractice({
	...mockMergeReviewFields,
	about: "REVIEWER",
	appliesWhen: {
		anyOf: [{ changedPath: ["**/*.swift"] }, { merged: true }],
		otherwise: "The change has no Swift code.",
	},
	questions: [{ key: "reason", text: "Does the change explain why?" }],
	criteria: "The updated default criteria.",
	script: "export default function practiceScript() { return {}; }",
	lineNotes: false,
});

const meta = preview.meta({
	component: HephaestusVersionPanel,
	parameters: { layout: "padded" },
	args: {
		kind: "practice",
		status: status(),
		disabled: false,
		onUseHephaestusVersion: fn(),
		onKeepCurrentDefinition: fn(),
	},
});

export const UsesDefault = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Uses Hephaestus default")).toBeVisible();
		await expect(
			canvas.queryByRole("button", { name: "Apply Hephaestus update" }),
		).not.toBeInTheDocument();
	},
});

export const Customized = meta.story({
	args: { status: status({ state: "EDITED_HERE" }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Restore Hephaestus default" })).toBeVisible();
		await expect(
			canvas.queryByRole("button", { name: "Keep saved version" }),
		).not.toBeInTheDocument();
	},
});

export const UpdateChangesReviewRules = meta.story({
	args: { status: status({ state: "UPDATE_WAITING", changeKind: "REVIEW" }), shipped },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/would change review rules/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Review Hephaestus update" }));
		await expect(await canvas.findByText("The updated default criteria.")).toBeVisible();
		await expect(canvas.getByText(/The work has merged/u)).toBeVisible();
		await expect(canvas.getByText(/Does the change explain why.*key: reason/u)).toBeVisible();
		await expect(canvas.getByText("Merged")).toBeVisible();
		await expect(canvas.queryByText(/scm\.pull_request\.merged/u)).not.toBeInTheDocument();
		await expect(
			canvas.getByText(/Review threads and decisions \(required in full\)/u),
		).toBeVisible();
		await expect(canvas.getByText("Reviewer")).toBeVisible();
		await expect(canvas.getByText(/Changes a path matching \*\*\/\*\.swift/u)).toBeVisible();
		await expect(canvas.getByText(/Otherwise: The change has no Swift code\./u)).toBeVisible();
		await expect(
			canvas.getByText("Feedback stays in the summary, not on a changed line."),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Keep saved version" })).toBeVisible();
	},
});

export const StandardWorkflow = meta.story({
	args: {
		status: status({ state: "EDITED_HERE" }),
		shipped: shippedPractice(),
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View Hephaestus default" }));
		await expect(await canvas.findByText("Standard")).toBeVisible();
		await expect(canvas.getByText("Not used in repository reviews")).toBeVisible();
	},
});

export const ReviewedByPeople = meta.story({
	args: {
		status: status({ state: "EDITED_HERE" }),
		shipped: shippedPractice({
			reviewedBy: {
				by: "PEOPLE",
				humanReason: {
					code: "NEEDS_PRODUCT_CONTEXT",
					description: "Only the team knows the product context.",
				},
				limits: [],
			},
		}),
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View Hephaestus default" }));
		await expect(
			await canvas.findByText("People Only the team knows the product context."),
		).toBeVisible();
	},
});

export const WordingOnlyUpdate = meta.story({
	args: { status: status({ state: "UPDATE_WAITING", changeKind: "WORDING" }), shipped },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/review rules would stay the same/iu)).toBeVisible();
	},
});

export const GroupAppearanceUpdate = meta.story({
	args: {
		kind: "group",
		status: status({ state: "UPDATE_WAITING", changeKind: "PRESENTATION" }),
		shipped: groupVersionFields({
			name: "Review-ready work",
			description: "Make every change easy to review.",
			icon: "PackageCheck",
			color: "sky",
		}),
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/would change the group’s name, description, icon, or color/u),
		).toBeVisible();
	},
});

export const NoHephaestusDefault = meta.story({
	args: { kind: "group", status: status({ state: "YOURS" }) },
});

export const RemovedFromDefaults = meta.story({
	args: { status: status({ state: "NO_LONGER_SHIPPED" }) },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Keep saved version as custom" }),
		).toBeVisible();
		await expect(
			canvas.queryByRole("button", { name: "Apply Hephaestus update" }),
		).not.toBeInTheDocument();
	},
});

export const TakingTheUpdate = meta.story({
	args: {
		status: status({ state: "UPDATE_WAITING", changeKind: "REVIEW" }),
		shipped,
		pending: "restore",
	},
});

export const KeepingSavedVersion = meta.story({
	args: {
		status: status({ state: "UPDATE_WAITING", changeKind: "REVIEW" }),
		shipped,
		pending: "keep",
	},
});

export const NarrowViewport = meta.story({
	args: { status: status({ state: "UPDATE_WAITING", changeKind: "REVIEW" }), shipped },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		await expectNoOverflowingElement(canvasElement);
	},
});

export const DefaultWithVisualAndGuide = meta.story({
	args: {
		status: status({ state: "EDITED_HERE" }),
		shipped: shippedPractice({
			guidance: {
				...catalogPracticeDefinition().guidance,
				visual: bundledGuidance.visual,
				guide: bundledGuidance.guide,
			},
		}),
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View Hephaestus default" }));
		await expect(canvas.getByRole("img", { name: bundledGuidance.visual.alt })).toBeVisible();
		await expect(canvas.getByText(/^## How to do it/u)).toBeVisible();
		await expect(canvas.queryByText(/<svg/u)).not.toBeInTheDocument();
	},
});

/**
 * Keeping the saved version from the keyboard. The button keeps focus while the request runs. Then
 * the entry is customized, the button is gone, and focus goes to the panel's heading, not to the
 * page.
 */
export const KeepByKeyboard = meta.story({
	args: { status: status({ state: "UPDATE_WAITING", changeKind: "REVIEW" }), shipped },
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => (
		<Stateful initial={{ status: args.status, keeping: false }}>
			{(current, set) => (
				<HephaestusVersionPanel
					{...args}
					status={current.status}
					pending={current.keeping ? "keep" : undefined}
					onKeepCurrentDefinition={() => {
						args.onKeepCurrentDefinition();
						set({ ...current, keeping: true });
						void standInRequest().then(() => {
							set({ status: status({ state: "EDITED_HERE" }), keeping: false });
						});
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args, canvas, canvasElement }) => {
		canvas.getByRole("button", { name: "Keep saved version" }).focus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onKeepCurrentDefinition).toHaveBeenCalledOnce();
		await expectPendingKeepsFocus(canvasElement, "Keeping saved version…");

		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Customized on this instance" })).toHaveFocus(),
		);
		await expect(canvas.queryByRole("button", { name: "Keep saved version" })).toBeNull();
	},
});

export const ShippedWorkflow = meta.story({
	args: {
		status: status({ state: "EDITED_HERE" }),
		shipped: practiceVersionFields(
			catalogPracticeDefinition(),
			"scm.pull_request",
			mockPracticeDefinitionOptions,
			handOffWorkflow,
		),
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View Hephaestus default" }));
		await expect(
			await canvas.findByText(/Issue handoff · Read the description → Check the issue link/u),
		).toBeVisible();
	},
});
