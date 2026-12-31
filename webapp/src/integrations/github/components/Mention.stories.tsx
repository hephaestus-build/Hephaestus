import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { GitHubReference } from "@/integrations/github/components/Reference";
import * as f from "@/integrations/github/foundations/fixtures";
import { author, reviewer, team } from "@/integrations/github/foundations/fixtures";
import { GitHubComment } from "./Comment";
import { Mention } from "./Mention";

/** Identify a person or team by their GitHub handle in a comment. */
const meta = preview.meta({
	component: Mention,
	parameters: { layout: "padded" },
	args: { login: author.login, viewer: false },
	render: (args) => (
		<GitHubComment thread comment={{ author: reviewer, when: "6 hours ago", body: "" }}>
			<p>
				<Mention {...args} />, can you check the first departure on Tuesday?
			</p>
		</GitHubComment>
	),
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("@moss-pier")).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});
export const Team = meta.story({ args: { login: team.login } });
export const MentionedYou = meta.story({ args: { viewer: true } });
export const Mentions = meta.story({
	render: () => (
		<div className="grid gap-6">
			<GitHubReference place={{ kind: "mention", login: f.author.login }} />
			<GitHubReference place={{ kind: "mention", login: f.team.login }} />
		</div>
	),
});
export const Phone = meta.story({
	args: { login: team.login },
	globals: { viewport: { value: "reflow" } },
});
