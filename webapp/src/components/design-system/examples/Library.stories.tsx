import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { PrimitiveCatalog } from "@/stories/PrimitiveCatalog";
import { expectNoPageOverflow } from "@/stories/reflow";

/** Live previews use the same controls, theme and overlay behavior as their individual stories. */
const meta = preview.meta({
	component: PrimitiveCatalog,
	parameters: {
		layout: "fullscreen",
		controls: { disable: true },
		chromatic: { disableSnapshot: true },
	},
});

export const Library = meta.story({ tags: ["!dev"] });

export const Narrow = meta.story({
	tags: ["!dev"],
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
	},
});
