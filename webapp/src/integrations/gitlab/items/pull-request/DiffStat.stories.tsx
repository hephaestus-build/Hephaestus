import preview from "#.storybook/preview";
import * as x from "@/integrations/gitlab/foundations/fixtures";
import { GitLabDiffStat } from "@/integrations/gitlab/items/pull-request/DiffStat";

const diffStatExample = () => (
	<GitLabDiffStat additions={x.change.additions} deletions={x.change.deletions} />
);

// Pair additions and deletions with their signs.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => diffStatExample() });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => diffStatExample(),
});
