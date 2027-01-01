import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Placeholder } from "./Placeholder";
import { PlaceholderText } from "./PlaceholderText";

const meta = preview.meta({
	component: Placeholder,
	args: examples.Placeholder,
	decorators: [
		(Story) => (
			<PartStage name="Placeholder">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });

export const LoadingTitle = meta.story({
	args: { label: examples.PlaceholderText.label },
	render: ({ label }) => <PlaceholderText header label={label} />,
});
export const Line = meta.story({
	args: { label: "Loading paragraph" },
	render: ({ label }) => <PlaceholderText label={label} />,
});
export const LoadingTitleOnPhone = meta.story({
	args: { label: examples.PlaceholderText.label },
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: ({ label }) => <PlaceholderText header label={label} />,
});
