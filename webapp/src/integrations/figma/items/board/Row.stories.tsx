import preview from "#.storybook/preview";
import { ItemReference } from "@/domain/items/ItemReference";
import { caption } from "@/integrations/figma/foundations/caption";
import { boardReference } from "@/integrations/figma/foundations/reference-fixtures";

const meta = preview.meta({
	component: ItemReference,
	parameters: { layout: "padded" },
	decorators: [caption("Row")],
	render: (args) => (
		<ul className="max-w-lg">
			<li className="border-b py-3">
				<ItemReference {...args} />
			</li>
		</ul>
	),
});
const args = boardReference("rich");
export const Default = meta.story({ args });
export const Light = meta.story({ args, globals: { theme: "light" } });
export const Dark = meta.story({ args, globals: { theme: "dark" } });
export const Phone = meta.story({ args, globals: { viewport: { value: "reflow" } } });
