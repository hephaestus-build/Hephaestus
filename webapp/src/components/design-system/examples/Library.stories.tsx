import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Toggle } from "@/components/ui/toggle";
import { Catalog } from "@/stories/Catalog";
import { PrimitiveCatalog } from "@/stories/PrimitiveCatalog";
import { expectNoPageOverflow } from "@/stories/reflow";
import { primitiveDocs } from "@/stories/story-groups";

declare const __PRIMITIVE_PARTS__: Record<string, string[]>;

/** Live previews use the same controls, theme and overlay behavior as their individual stories. */
const meta = preview.meta({
	tags: ["!autodocs", "!dev"],
	component: PrimitiveCatalog,
	render: () => <PrimitiveCatalog exportsByFile={__PRIMITIVE_PARTS__} />,
	parameters: {
		layout: "fullscreen",
		chromatic: { disableSnapshot: true },
	},
});

export const Library = meta.story({
	play: async ({ canvas, userEvent }) => {
		const messages = canvas.getByRole("navigation", { name: "Mailbox" });
		const archive = within(messages).getByRole("button", { name: "Archive" });
		const inbox = within(messages).getByRole("button", { name: "Inbox" });
		await expect(inbox).toHaveAttribute("aria-current", "page");
		archive.focus();
		await userEvent.keyboard("{Enter}");
		await expect(archive).toHaveAttribute("aria-current", "page");
		await expect(inbox).not.toHaveAttribute("aria-current");
		await userEvent.click(inbox);
	},
});

export const Narrow = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: async ({ canvas, userEvent }) => {
		await expectNoPageOverflow();
		const search = canvas.getByRole("searchbox", { name: "Find a primitive" });
		await userEvent.type(search, "dialog");
		await expect(canvas.queryByRole("dialog")).toBeNull();
		const trigger = canvas.getByRole("button", { name: "Read guidance" });
		await userEvent.click(trigger);
		await expect(await canvas.findByRole("dialog", { name: "Explain the change" })).toBeVisible();
		await userEvent.keyboard("{Escape}");
		await expect(trigger).toHaveFocus();
		await userEvent.click(canvas.getByRole("button", { name: "Clear search" }));
		await expect(search).toHaveFocus();
		await expect(search).toHaveValue("");
		await expect(canvas.getByRole("link", { name: "Tree" })).toBeVisible();
	},
});

export const FindByExport = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		const search = canvas.getByRole("searchbox", { name: "Find a primitive" });
		await userEvent.type(search, "SearchInput");
		await expect(canvas.getByRole("link", { name: "Input Group SearchInput" })).toHaveAttribute(
			"href",
			"./?path=/docs/ui-fields-input-group--docs",
		);
		await expect(canvas.getByText("SearchInput")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const CompareThemes = meta.story({
	globals: { theme: "dark" },
	play: async ({ canvas, userEvent }) => {
		const search = canvas.getByRole("searchbox", { name: "Find a primitive" });
		await userEvent.type(search, "UI-62");
		const toggle = canvas.getByRole("button", { name: "Compare themes" });
		await userEvent.click(toggle);
		await expect(canvas.getByRole("group", { name: "Item, light" })).toBeVisible();
		await expect(canvas.getByRole("group", { name: "Item, dark" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Copy UI-62" })).toBeEnabled();
		await userEvent.click(toggle);
		await expect(canvas.queryByRole("group", { name: "Item, dark" })).toBeNull();
		await userEvent.clear(search);
		await userEvent.type(search, "UI-18");
		const pageFill = getComputedStyle(
			canvas.getByRole("checkbox", { checked: false }),
		).backgroundColor;
		await userEvent.click(toggle);
		const fill = (theme: string) => {
			const sample = within(canvas.getByRole("group", { name: `Checkbox, ${theme}` }));
			return getComputedStyle(sample.getByRole("checkbox", { checked: false })).backgroundColor;
		};
		await expect(fill("dark")).toBe(pageFill);
		await expect(fill("light")).toBe("rgba(0, 0, 0, 0)");
	},
});

/** A guide can start with paired samples, including one that needs the full row. */
export const PairedExamples = meta.story({
	render: () => (
		<Catalog
			compareByDefault
			groups={[
				{
					name: "Reading",
					hint: "Choose what to read next.",
					parts: [
						{
							id: "READ-01",
							name: "Bookmark",
							href: primitiveDocs("toggle"),
							sample: <Toggle>Bookmark</Toggle>,
						},
						{
							id: "READ-02",
							name: "Follow",
							href: primitiveDocs("toggle"),
							hint: "Subscribe to updates.",
							wide: true,
							sample: <Toggle>Follow</Toggle>,
						},
					],
				},
			]}
		/>
	),
	play: async ({ canvas, userEvent }) => {
		const sample = (theme: string) =>
			within(canvas.getByRole("group", { name: `Follow, ${theme}` })).getByRole("button", {
				name: "Follow",
			});
		await userEvent.click(sample("light"));
		await expect(sample("light")).toHaveAttribute("aria-pressed", "true");
		await expect(sample("dark")).toHaveAttribute("aria-pressed", "false");
		await userEvent.click(canvas.getByRole("button", { name: "Reset previews" }));
		await expect(sample("light")).toHaveAttribute("aria-pressed", "false");
		await userEvent.click(canvas.getByRole("button", { name: "RTL previews" }));
		await expect(sample("dark")).toHaveStyle({ direction: "rtl" });
		const search = canvas.getByRole("searchbox", { name: "Find an example" });
		await userEvent.type(search, "subscribe");
		await expect(canvas.getByText("Subscribe to updates.")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: "Bookmark" })).toBeNull();
		await userEvent.clear(search);
		await userEvent.type(search, "read02");
		await expect(canvas.getByRole("button", { name: "Copy READ-02" })).toBeEnabled();
		await expect(canvas.queryByRole("link", { name: "Bookmark" })).toBeNull();
	},
});
