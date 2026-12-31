import { cn } from "cn";
import preview from "#.storybook/preview";
import { GitHubHeading } from "@/integrations/github/items/pull-request/Work";
import s from "@/integrations/github/foundations/Primer.module.css";

const meta = preview.meta({ parameters: { layout: "padded" } });

export const Typography = meta.story({
	render: () => (
		<div className={cn(s.base, s.stack)}>
			<GitHubHeading work={{ title: "Night service", reference: "#324" }} />
			<span>Keep late ferries on the board</span>
			<small className={s.muted}>Updated 38 minutes ago</small>
			<code>src/service-day.ts</code>
		</div>
	),
});
