import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { OutlineCollectionIcon } from "./CollectionIcon";

const meta = preview.meta({
	component: OutlineCollectionIcon,
	args: examples.CollectionIcon,
	decorators: [
		(Story) => (
			<PartStage name="CollectionIcon">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Letter = meta.story({ args: { icon: "letter" } });
export const Emoji = meta.story({ args: { icon: "📚" } });
export const Collapsed = meta.story({ args: { icon: "collection" } });
export const Expanded = meta.story({ args: { icon: "collection", expanded: true } });
export const Private = meta.story({ args: { icon: "collection", private: true } });
export const Custom = meta.story({ args: { icon: "0d1a2f3c-4b5e-4a6d-8f90-1a2b3c4d5e6f" } });
export const Unknown = meta.story({ args: { icon: "no-icon" } });
export const Missing = meta.story({ args: { icon: null } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
