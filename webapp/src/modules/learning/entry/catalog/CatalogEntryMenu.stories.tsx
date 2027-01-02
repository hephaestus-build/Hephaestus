import { expect, fn, screen, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import { CatalogEntryMenu } from "./CatalogEntryMenu";

const meta = preview.meta({
	component: CatalogEntryMenu,
	parameters: { layout: "centered" },
	args: {
		name: "Keep the change reviewable",
		offered: true,
		pending: false,
		editLink: <a href="?entry=keep-the-change-reviewable" />,
		onSetOffered: fn(),
	},
});

async function openMenu() {
	await userEvent.click(
		screen.getByRole("button", { name: "More actions for Keep the change reviewable" }),
	);
	return within(await screen.findByRole("menu"));
}

export const Default = meta.story({
	play: async ({ args }) => {
		const menu = await openMenu();
		await expect(menu.getByRole("menuitem", { name: "Edit" })).toHaveAttribute(
			"href",
			"?entry=keep-the-change-reviewable",
		);
		await userEvent.click(menu.getByRole("menuitem", { name: "Exclude from workspaces" }));
		await expect(args.onSetOffered).toHaveBeenCalledWith(false);
	},
});

export const Excluded = meta.story({
	args: { offered: false },
	play: async ({ args }) => {
		const menu = await openMenu();
		await userEvent.click(menu.getByRole("menuitem", { name: "Include for workspaces" }));
		await expect(args.onSetOffered).toHaveBeenCalledWith(true);
	},
});

/** On the page of the entry it also ends the text that was written here. */
export const OnItsPage = meta.story({
	args: { editLink: undefined, end: { label: "Delete practice", onSelect: fn() } },
	play: async ({ args }) => {
		const menu = await openMenu();
		await expect(menu.queryByRole("menuitem", { name: "Edit" })).toBeNull();
		await userEvent.click(menu.getByRole("menuitem", { name: "Delete practice" }));
		await expect(args.end?.onSelect).toHaveBeenCalledOnce();
	},
});

/** Every action here would leave the text on the screen behind, so the menu says what comes first. */
export const WithUnsavedChanges = meta.story({
	args: {
		editLink: undefined,
		unsaved: true,
		end: { label: "Use the text from Hephaestus", onSelect: fn() },
	},
	play: async () => {
		const menu = await openMenu();
		await expect(menu.getByText("Save your changes first")).toBeVisible();
		for (const item of menu.getAllByRole("menuitem")) {
			await expect(item).toHaveAttribute("aria-disabled", "true");
		}
	},
});
