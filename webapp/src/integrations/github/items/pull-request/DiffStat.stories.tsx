import { cn } from "cn";
import preview from "#.storybook/preview";
import { GitHubDiffStat } from "@/integrations/github/components/Diff";
import * as f from "@/integrations/github/foundations/fixtures";
import s from "@/integrations/github/foundations/Primer.module.css";

const diffStatExample = () => (
	<div className={cn(s.base, s.stack)}>
		<GitHubDiffStat changes={f.pull.changes} />
		<GitHubDiffStat changes={{ additions: 0, deletions: 1902 }} />
		<GitHubDiffStat changes={{ additions: 2, deletions: 1 }} />
	</div>
);

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Summarize additions and deletions. */
export const Default = meta.story({ render: () => diffStatExample() });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => diffStatExample(),
});
