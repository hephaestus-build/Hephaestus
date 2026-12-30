import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import * as q from "@/integrations/slack/foundations/Lifecycle/showcase";
import d from "@/integrations/slack/foundations/Lifecycle/guide.module.css";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { SearchResults } from "./SearchResults";

const meta = preview.meta({
	component: SearchResults,
	args: { query: "saved stops", filters: q.filters, results: q.results },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("SearchResults") },
});
export const Default = meta.story();
export const Empty = meta.story({ args: { results: [] } });
export const NoModifiers = meta.story({ args: { filters: [] } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<div className={d.narrow}>
			<div className={d.preview}>
				<SearchResults {...args} />
			</div>
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("in:#maps")).toBeVisible();
		await expect(canvas.getByText("Workflows")).toBeVisible();
		await expect(canvas.getByText("Sort")).toBeVisible();
	},
});
