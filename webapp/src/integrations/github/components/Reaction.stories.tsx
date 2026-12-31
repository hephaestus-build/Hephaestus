import preview from "#.storybook/preview";
import { GitHubReactions } from "@/integrations/github/components/Comment";

const reactionExample = () => (
	<GitHubReactions
		items={[
			{ content: "+1", count: 5, viewerHasReacted: true },
			{ content: "-1", count: 1 },
			{ content: "laugh", count: 2 },
			{ content: "hooray", count: 3 },
			{ content: "confused", count: 1 },
			{ content: "heart", count: 4 },
			{ content: "rocket", count: 3 },
			{ content: "eyes", count: 2 },
		]}
	/>
);

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Summarize the reactions on one comment. */
export const Default = meta.story({ render: () => reactionExample() });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => reactionExample(),
});
