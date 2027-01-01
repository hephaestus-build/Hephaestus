import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Icons } from "./Icons";

const meta = preview.meta({ component: Icons });
export const Catalogue = meta.story();
export const FindIcon = meta.story({
	play: async ({ canvas, userEvent }) => {
		const search = canvas.getByRole("searchbox", { name: "Find an Outline icon" });
		await userEvent.type(search, "journal");
		await expect(canvas.getByText("JournalExpanded")).toBeVisible();
		await expect(canvas.queryByText("Document", { selector: "strong" })).toBeNull();
		await userEvent.type(search, "zzz");
		await expect(canvas.getByRole("status")).toHaveTextContent("No matching icons");
		await userEvent.clear(search);
		await expect(canvas.getByText("Document", { selector: "strong" })).toBeVisible();
	},
});
export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
