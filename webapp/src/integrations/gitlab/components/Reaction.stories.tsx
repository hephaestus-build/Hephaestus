import { cn } from "cn";
import preview from "#.storybook/preview";
import { GitLabReaction } from "@/integrations/gitlab/components/Reaction";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

const reactionExample = () => (
	<div className={cn(css.base, css.row)}>
		<GitLabReaction reaction={{ name: "thumbsup", count: 2, reacted: true }} />
		<GitLabReaction reaction={{ name: "thumbsdown", count: 0 }} />
		<GitLabReaction reaction={{ name: "🎉", count: 1 }} />
	</div>
);

// Show the count and whether you reacted.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => reactionExample() });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => reactionExample(),
});
