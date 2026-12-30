import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { grammar, merge, sources } from "@/stories/integrations/examples";
import { SourceLabel } from "./SourceLabel";

const meta = preview.meta({
	component: SourceLabel,
	parameters: { layout: "padded" },
	args: { source: grammar.source({ provider: merge.origin.provider, serverUrl: merge.url }) },
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("code.example.org")).toBeVisible();
	},
});
export const PublicSite = meta.story({
	args: { source: grammar.source({ provider: merge.origin.provider, host: "gitlab.com" }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("GitLab")).toBeVisible();
		await expect(canvas.queryByText("gitlab.com")).toBeNull();
	},
});
export const AllSources = meta.story({
	render: () => (
		<div className="grid gap-3">
			{sources.map((source) => (
				<SourceLabel source={source} key={source.sourceKey} />
			))}
		</div>
	),
});
export const Unknown = meta.story({ args: { source: grammar.source({}) } });
