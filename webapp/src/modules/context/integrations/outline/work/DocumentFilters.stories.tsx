import { expect, fn, screen } from "storybook/test";

import preview from "#.storybook/preview";

import { collections } from "@/stories/outline-documents";
import { DocumentFilters } from "./DocumentFilters";

const meta = preview.meta({
	component: DocumentFilters,
	parameters: { layout: "padded" },
	args: { collections, filter: {}, onChange: fn() },
	render: (args) => (
		<div className="flex flex-wrap items-center gap-2">
			<DocumentFilters {...args} />
		</div>
	),
});

/** Nothing narrows the documents. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Comments" }));
		await userEvent.click(await screen.findByRole("option", { name: "No unresolved comments" }));
		await expect(args.onChange).toHaveBeenLastCalledWith({ unresolved: false });
	},
});

/** Each filter is set. The day of the last edit comes from a number of the page. */
export const Narrowed = meta.story({
	args: {
		filter: { collection: ["field-notes"], unresolved: true, quietSince: "2026-10-02" },
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /Clear not edited since/u }));
		await expect(args.onChange).toHaveBeenLastCalledWith({ quietSince: undefined });
	},
});

/** The list of a count of all documents, which does not keep to the period of the page. */
export const AtAnyTime = meta.story({
	args: { filter: { collection: ["field-notes"], anytime: true } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("Edited: at any time")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /Clear edited/u }));
		await expect(args.onChange).toHaveBeenLastCalledWith({ anytime: undefined });
	},
});

/** The reader can open no collection by name, so only the comments narrow the documents. */
export const NoCollections = meta.story({
	args: { collections: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: /Collection/u })).not.toBeInTheDocument();
	},
});
