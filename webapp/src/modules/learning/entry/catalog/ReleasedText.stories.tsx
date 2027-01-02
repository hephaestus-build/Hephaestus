import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { catalogEntryByKey } from "./catalog-examples";
import { ReleasedText } from "./ReleasedText";

const DECIDED = "released-text-story-heading";

const meta = preview.meta({
	component: ReleasedText,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<div className="space-y-6">
				<h1 id={DECIDED} tabIndex={-1}>
					Keep each commit to one logical change
				</h1>
				<Story />
			</div>
		),
	],
	args: {
		entry: catalogEntryByKey("one-logical-change"),
		nameOf: (key) => catalogEntryByKey(key).content.text.name,
		unsaved: false,
		pending: null,
		busy: false,
		decidedFocusId: DECIDED,
		onTake: fn(),
		onKeep: fn(),
	},
});

/** A release brought another text after an admin changed this one. What helps is compared too. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(
			canvas.getByRole("heading", { name: "Hephaestus has a new text for this practice" }),
		).toBeVisible();
		await expect(canvas.getByRole("group", { name: "Summary" })).toHaveTextContent(
			/New: Each commit does one thing\. A reviewer follows/u,
		);
		const helps = canvas.getByRole("group", { name: "What helps" });
		await expect(helps).toHaveTextContent("Ours: How to stack changes");
		await expect(helps).not.toHaveTextContent("New:");

		await userEvent.click(canvas.getByRole("button", { name: "Keep ours" }));
		await expect(args.onKeep).toHaveBeenCalledOnce();
		await userEvent.click(canvas.getByRole("button", { name: "Take the new text" }));
		await expect(args.onTake).toHaveBeenCalledOnce();
	},
});

/** The admin decided before, so the comparison stands folded and only the way back is open. */
export const ChangedHere = meta.story({
	args: { entry: catalogEntryByKey("working-together") },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("group", { name: "Name" })).toBeNull();
		await userEvent.click(
			canvas.getByRole("button", { name: "Compare with the text from Hephaestus" }),
		);
		await expect(await canvas.findByRole("group", { name: "Name" })).toHaveTextContent(
			/Ours: Working together.*New: Teamwork/u,
		);
		await expect(canvas.getByRole("group", { name: "Color" })).toHaveTextContent(
			/Ours: Purple.*New: Blue/u,
		);
		await expect(canvas.queryByRole("button", { name: "Keep ours" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Use the text from Hephaestus" }));
		await expect(args.onTake).toHaveBeenCalledOnce();
	},
});

export const NoLongerReleased = meta.story({
	args: { entry: catalogEntryByKey("pair-on-risky-changes") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus no longer brings this practice")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** The text from Hephaestus as it is has nothing to compare. */
export const AsReleased = meta.story({
	args: { entry: catalogEntryByKey("limiting-work") },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("heading")).toHaveLength(1);
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** The comparison is about the saved text, so a decision waits until the admin saved theirs. */
export const WithUnsavedChanges = meta.story({
	args: { unsaved: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Save your changes before you decide.")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Keep ours" })).toBeDisabled();
		await expect(canvas.getByRole("button", { name: "Take the new text" })).toBeDisabled();
	},
});

export const Keeping = meta.story({
	args: { pending: "KEEP", busy: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Keep ours" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

export const Narrow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("group", { name: "Summary" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
