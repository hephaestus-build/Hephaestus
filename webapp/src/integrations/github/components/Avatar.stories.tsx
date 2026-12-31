import { cn } from "cn";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { GitHubAvatar } from "@/integrations/github/components/Identity";
import * as f from "@/integrations/github/foundations/fixtures";
import { metrics } from "@/integrations/github/foundations/metrics";
import s from "@/integrations/github/foundations/Primer.module.css";

const avatarExample = () => (
	<div className={cn(s.base, s.group)}>
		{[metrics.icon, metrics.avatar, metrics.inline, metrics.large, metrics.portrait].map((n) => (
			<GitHubAvatar key={n} actor={f.author} size={n} />
		))}
		<GitHubAvatar actor={f.team} size={metrics.large} />
		<span className="sr-only">Personal and team avatars</span>
	</div>
);

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Show the identity attached to an action. */
export const Default = meta.story({ render: () => avatarExample() });
export const WithoutPicture = meta.story({
	render: () => (
		<div className={cn(s.base, s.group)}>
			{[f.author, f.team, f.bot, f.app].map((actor) => (
				<GitHubAvatar
					key={actor.login}
					actor={{ kind: actor.kind, login: actor.login }}
					size={metrics.large}
				/>
			))}
		</div>
	),
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("MP")).toBeVisible();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => avatarExample(),
});
