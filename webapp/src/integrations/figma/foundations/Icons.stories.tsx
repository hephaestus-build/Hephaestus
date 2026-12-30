import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Icons } from "./Icons";

const meta = preview.meta({
	component: Icons,
	parameters: {
		layout: "padded",
		docs: {
			description: {
				component:
					"Search for the symbol that identifies a file, layer, action or state on light and dark surfaces.",
			},
		},
	},
});

export const Catalogue = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2, name: "Icons" })).toBeVisible();
	},
});
export const Search = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("searchbox", { name: "Find an icon" });
		await userEvent.type(field, "connector");
		await expect(canvas.getByText("connector")).toBeVisible();
		await expect(canvas.queryByText("trash")).toBeNull();
		await userEvent.type(field, " xyz");
		await expect(canvas.getByText("No icons match this search.")).toBeVisible();
		await userEvent.clear(field);
		await expect(canvas.getByText("trash")).toBeVisible();
	},
});

export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
