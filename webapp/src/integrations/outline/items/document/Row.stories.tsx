import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ItemReference } from "@/integrations/items/ItemReference";
import { referenceExample } from "@/integrations/outline/foundations/reference-fixtures";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: ItemReference,
	args: referenceExample("rich"),
	render: (args) => (
		<div className="mx-auto max-w-2xl min-w-0 text-sm">
			<ItemReference {...args} />
		</div>
	),
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Crossing the river")).toBeVisible();
		canvas.getByText("Published");
		await expectNoPageOverflow();
	},
});
export const Light = meta.story({ globals: { theme: "light" } });
export const Dark = meta.story({ globals: { theme: "dark" } });
export const Phone = meta.story({
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
