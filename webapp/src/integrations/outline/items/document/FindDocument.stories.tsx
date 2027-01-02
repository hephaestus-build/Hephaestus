import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { FindDocument } from "./EditorChrome";

const meta = preview.meta({
	component: FindDocument,
	args: examples.FindDocument,
	decorators: [
		(Story) => (
			<PartStage name="FindDocument">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const NoMatches = meta.story({
	args: { query: "overnight ferry", results: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Search documents for/u)).toHaveTextContent(
			"Search documents for “overnight ferry”",
		);
		await expect(canvas.queryByText("No results")).toBeNull();
	},
});
export const Empty = meta.story({ args: { query: "", results: [] } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
