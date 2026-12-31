import preview from "#.storybook/preview";
import { boardReference } from "@/integrations/figma/foundations/reference-fixtures";
import { ItemReference } from "@/integrations/items/ItemReference";

const meta = preview.meta({
	component: ItemReference,
	parameters: { layout: "padded" },
	render: (args) => (
		<p className="text-sm">
			We chose offline maps in <ItemReference {...args} />.
		</p>
	),
});
const args = boardReference("short");
export const Default = meta.story({ args });
export const Light = meta.story({ args, globals: { theme: "light" } });
export const Dark = meta.story({ args, globals: { theme: "dark" } });
export const Phone = meta.story({ args, globals: { viewport: { value: "reflow" } } });
