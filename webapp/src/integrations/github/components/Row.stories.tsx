import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";
import { ItemReference } from "@/integrations/items/ItemReference";
import { expectNoPageOverflow } from "@/stories/reflow";
import { referenceExample } from "./reference-fixtures";

/** Show a change with its author, checks and labels in a work list. */
const meta = preview.meta({
	component: ItemReference,
	args: referenceExample("rich"),
	argTypes: { level: { control: false } },
	parameters: { layout: "padded" },
	render: (args) => (
		<div className="mx-auto max-w-2xl min-w-0 text-sm wrap-anywhere">
			<ItemReference {...args} />
		</div>
	),
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Route tests/u)).toBeVisible();
	},
});
export const Light = meta.story({ globals: { theme: "light" } });
export const Dark = meta.story({ globals: { theme: "dark" } });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const PullRequest = meta.story({
	render: () => <Sample ids={[250]} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("harbor-notes/timetable#324")).toBeVisible();
		await expect(canvas.getByRole("img", { name: "moss-pier" })).toBeVisible();
		await expect(canvas.queryByRole("img", { name: /dune-lark/u })).toBeNull();
	},
});
export const MixedWork = meta.story({ render: () => <Sample ids={[261]} /> });
export const Compact = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[250]} register="compact" />,
});
