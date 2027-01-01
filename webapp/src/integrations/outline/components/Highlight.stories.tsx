import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Highlight } from "./Highlight";
import { SearchHighlight } from "./SearchHighlight";

const meta = preview.meta({
	component: Highlight,
	args: examples.Highlight,
	decorators: [
		(Story) => (
			<PartStage name="Highlight">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Gray = meta.story({ args: { tone: "gray" } });
export const Orange = meta.story({ args: { tone: "orange" } });
export const Green = meta.story({ args: { tone: "green" } });
export const Blue = meta.story({ args: { tone: "blue" } });
export const Purple = meta.story({ args: { tone: "purple" } });
export const Pink = meta.story({ args: { tone: "pink" } });
export const Red = meta.story({ args: { tone: "red" } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });

export const SearchTerm = meta.story({
	render: () => <SearchHighlight {...examples.SearchHighlight} />,
});
export const SearchOnPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <SearchHighlight {...examples.SearchHighlight} />,
});
