import type { Decorator } from "@storybook/react-vite";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { handOffWorkflow } from "@/areas/learning/catalog/admin/fixtures";
import { Button } from "@/components/ui/button";
import { WorkOptionsContext } from "@/domain/items/work-options";
import { expectNoOverflowingElement } from "@/stories/reflow";

import {
	mockDocumentItemType,
	mergeRequestOption,
	mockPullRequestItemType,
	mockDefinitionOptions,
	practiceValueOf,
} from "./fixtures";
import {
	PracticeDefinitionForm,
	type PracticeDefinitionSubmission,
} from "./PracticeDefinitionForm";

const groups = [
	{ slug: "review-ready-work", name: "Review-ready work" },
	{ slug: "code-quality", name: "Code quality" },
];

type Submit = (value: PracticeDefinitionSubmission) => void | Promise<void>;

const submit = fn<Submit>();

function lastSaved(): PracticeDefinitionSubmission | undefined {
	return submit.mock.lastCall?.[0];
}

const fullHeight: Decorator = (Story) => (
	<div className="flex h-dvh flex-col">
		<Story />
	</div>
);

const meta = preview.meta({
	component: PracticeDefinitionForm,
	args: {
		groups,
		definitionOptions: mockDefinitionOptions,
		pending: false,
		cancelAction: (
			<Button type="button" variant="outline">
				Cancel
			</Button>
		),
		onSubmit: submit,
	},
	argTypes: { cancelAction: { control: false } },
	parameters: { layout: "fullscreen" },
	decorators: [fullHeight],
});

function editing(initialData = practiceValueOf()) {
	return { mode: "edit" as const, initialData };
}

export const Create = meta.story({
	args: { mode: "create" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radio", { name: /^Pull request\b(?! review)/u })).toBeChecked();
		const strip = within(canvas.getByRole("group", { name: "Review on" }));
		await expect(strip.getByRole("checkbox", { name: /^Opened/u })).toBeChecked();
		await expect(strip.getByRole("checkbox", { name: /^Merged/u })).not.toBeChecked();
		await expect(canvas.getByRole("radio", { name: /^Hephaestus/u })).toBeChecked();
		// The submit writes, so page tools leave it to the person (ADR 0170 decision 3).
		await expect(canvas.getByRole("button", { name: "Create practice" })).toHaveAttribute(
			"data-agent-confirm",
			"Creates this practice.",
		);
	},
});

export const GitLabWorkspace = meta.story({
	args: { mode: "create" },
	decorators: [
		(Story) => (
			<WorkOptionsContext value={[mergeRequestOption]}>
				<Story />
			</WorkOptionsContext>
		),
	],
	play: async ({ canvas, userEvent }) => {
		const change = canvas.getByRole("radio", { name: /^Merge request\b/u });
		await expect(change).toBeChecked();
		await userEvent.click(canvas.getByRole("radio", { name: /^Issue\b/u }));
		await userEvent.click(change);
		await expect(change).toBeChecked();
		const strip = within(canvas.getByRole("group", { name: "Review on" }));
		await expect(strip.getByRole("checkbox", { name: /^Merged/u })).not.toBeChecked();
	},
});

export const DocumentsFirst = meta.story({
	args: {
		mode: "create",
		definitionOptions: {
			...mockDefinitionOptions,
			itemTypes: [mockDocumentItemType, mockPullRequestItemType],
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("radio", { name: /^Document/u })).toBeChecked();
		await userEvent.click(canvas.getByRole("button", { name: /Technical settings/u }));
		const position = canvas.getByRole("switch", { name: "Comment at a place" });
		await expect(position).toBeChecked();
		await userEvent.click(position);
		await expect(position).not.toBeChecked();
	},
});

export const Edit = meta.story({
	args: editing(),
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("radio", { name: /^Issue/u })).toBeNull();
		await expect(canvas.getByRole("checkbox", { name: "Ready for review" })).toBeChecked();
		await expect(canvas.getByRole("combobox", { name: /^About/u })).toHaveTextContent("Author");
		await expect(canvas.getByRole("button", { name: "Add condition" })).toBeVisible();
		await expect(canvas.queryByRole("textbox", { name: "File paths 1" })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Save changes" })).toHaveAttribute(
			"data-agent-confirm",
			"Saves your changes to this practice.",
		);
	},
});

export const AboutWhoeverMergedIt = meta.story({
	args: editing(),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: /^About/u }));
		const listbox = await screen.findByRole("listbox", { name: "About" });
		await expect(within(listbox).getByRole("option", { name: "The work" })).toBeVisible();
		await userEvent.click(within(listbox).getByRole("option", { name: "Whoever merged it" }));
		await expect(canvas.getByRole("combobox", { name: /^About/u })).toHaveTextContent(
			"Whoever merged it",
		);
	},
});

export const ReviewedByPeople = meta.story({
	args: editing(
		practiceValueOf({
			reads: { sources: [] },
			reviewedBy: {
				by: "PEOPLE",
				humanReason: {
					code: "DECIDED_IN_A_MEETING",
					description: "The trade-off was agreed in a meeting no review can read.",
				},
				limits: [],
			},
		}),
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radio", { name: /^People/u })).toBeChecked();
		await expect(canvas.getByRole("textbox", { name: /Why do people review it/u })).toHaveValue(
			"The trade-off was agreed in a meeting no review can read.",
		);
		await expect(canvas.queryByRole("group", { name: "Reads" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: /^Script/u })).toBeNull();
	},
});

export const ReviewedByNobody = meta.story({
	args: editing(practiceValueOf({ script: "export default 1;" })),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("radio", { name: /^Nobody/u }));
		await expect(
			canvas.getByText(
				"Hephaestus keeps the read sources unused while it does not review this practice. Choose Hephaestus again to use them.",
			),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Save changes" }));
		await waitFor(async () => expect(submit).toHaveBeenCalledOnce());
		const definition = lastSaved()?.definition;
		await expect(definition?.reviewedBy).toEqual({ by: "NOBODY", humanReason: null, limits: [] });
		await expect(definition?.script).toBeNull();
	},
});

export const HiddenLimit = meta.story({
	args: editing(),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add limit" }));
		const nobody = canvas.getByRole("radio", { name: /^Nobody/u });
		await userEvent.click(nobody);
		await userEvent.click(canvas.getByRole("button", { name: "Save changes" }));
		await expect(nobody).toHaveFocus();
		await userEvent.click(canvas.getByRole("link", { name: /^A kept review limit/u }));
		await waitFor(async () => expect(nobody).toHaveFocus());
		await userEvent.click(canvas.getByRole("button", { name: "Save changes" }));
		await expect(nobody).toHaveFocus();
		await expect(submit).not.toHaveBeenCalled();
	},
});

// Complete withholds the review on a partial capture; an unavailable optional source permits no claim about the work.
export const ReadsCompleteVersusRequired = meta.story({
	args: editing(
		practiceValueOf({
			reads: {
				sources: [
					{ source: "scm.pull-request.core", need: "REQUIRED" },
					{ source: "scm.review-threads", need: "COMPLETE" },
					{ source: "scm.repository.tree", need: "OPTIONAL" },
				],
			},
		}),
	),
	play: async ({ canvas }) => {
		const reads = within(canvas.getByRole("group", { name: "Reads" }));
		await expect(reads.getByText("· captured whole")).toBeVisible();
		await expect(reads.getByText("Repository files and history")).toBeVisible();
	},
});

/** The form has no control for the file extensions, so a save keeps them. */
export const KeepsFileExtensions = meta.story({
	args: editing(
		practiceValueOf({
			reads: { ...practiceValueOf().definition.reads, extensions: [".java", ".ts"] },
		}),
	),
	play: async ({ canvas, userEvent }) => {
		const goingWell = canvas.getByRole("textbox", { name: "Going well" });
		await expect(goingWell).toHaveValue(
			"You keep each change small enough to review in one sitting.",
		);
		await userEvent.clear(goingWell);
		await userEvent.paste("You keep every change to one purpose.");
		await userEvent.click(canvas.getByRole("button", { name: "Save changes" }));
		await waitFor(async () => expect(submit).toHaveBeenCalledOnce());
		await expect(lastSaved()?.definition.reads.extensions).toEqual([".java", ".ts"]);
		await expect(lastSaved()?.definition.guidance.goingWell).toBe(
			"You keep every change to one purpose.",
		);
	},
});

export const SavePending = meta.story({
	args: { ...editing(), pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Saving…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(canvas.getByRole("textbox", { name: /^Name/u })).toBeDisabled();
	},
});

export const SaveFailure = meta.story({
	args: {
		...editing(),
		onSubmit: fn<Submit>(async () => {
			throw new Error("Conflict");
		}),
	},
	play: async ({ canvas, userEvent }) => {
		const name = canvas.getByRole("textbox", { name: /^Name/u });
		await userEvent.clear(name);
		await userEvent.paste("Small, reviewable changes");
		await userEvent.click(canvas.getByRole("button", { name: "Save changes" }));
		await expect(name).toHaveValue("Small, reviewable changes");
		await expect(canvas.getByRole("button", { name: "Save changes" })).toBeEnabled();
	},
});

export const Refused = meta.story({
	args: { mode: "create" },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Create practice" }));
		await expect(canvas.getByRole("textbox", { name: /^Name\b/u })).toHaveFocus();
		const summary = canvas
			.getByRole("heading", { name: /^There are \d+ problems$/u })
			.closest<HTMLElement>("[role=alert]");
		if (summary === null) {
			throw new Error("The error summary must be announced as an alert.");
		}
		await expect(
			within(summary)
				.getAllByRole("link")
				.map((link) => link.textContent),
		).toEqual([
			"Enter a name of 3 to 128 characters.",
			"Enter what to look for.",
			"Set at least one source to Required. A review cannot run without one.",
			"Enter an identifier of 1–64 lowercase letters, numbers and single hyphens.",
		]);
		await expect(submit).not.toHaveBeenCalled();
	},
});

export const NarrowViewport = meta.story({
	args: { mode: "create" },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		await expectNoOverflowingElement(canvasElement);
	},
});

export const ReservedIdentifier = meta.story({
	args: { mode: "create" },
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(canvas.getByRole("textbox", { name: /^Name\b/u }), "Reviews");
		await userEvent.click(canvas.getByRole("button", { name: "Create practice" }));
		const link = canvas.getByRole("link", {
			name: "This identifier is not available. Choose a different one.",
		});
		await userEvent.click(link);
		await expect(canvas.getByRole("textbox", { name: "Identifier" })).toHaveValue("reviews");
		await expect(canvas.getByRole("textbox", { name: "Identifier" })).toHaveFocus();
		await expect(submit).not.toHaveBeenCalled();
	},
});

export const WorkflowPackage = meta.story({
	args: { ...editing(), workflowPackage: handOffWorkflow },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/Issue handoff · Read the description → Check the issue link/u),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /^Script/u })).toBeNull();
	},
});
