import preview from "#.storybook/preview";
import { GitHubBranch } from "@/integrations/github/components/Reference";
import { State } from "@/integrations/github/components/State";
import { branch } from "@/integrations/github/components/states";
import * as f from "@/integrations/github/foundations/fixtures";

const inlineNameExample = () => <GitHubBranch name={f.pull.head} />;

const meta = preview.meta({ parameters: { layout: "padded" } });
export const States = meta.story({
	render: () => (
		<div className="grid gap-6">
			<State state={branch.DEFAULT} />
			<State state={branch.PROTECTED} />
			<State state={branch.DELETED} />
			<State state={branch.RESTORED} />
		</div>
	),
});

/** Show a branch name inline in prose. */
export const InlineName = meta.story({ render: () => inlineNameExample() });
export const InlineNameOnPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => inlineNameExample(),
});
