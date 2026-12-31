import { cn } from "cn";
import preview from "#.storybook/preview";
import { GitHubIdentity } from "@/integrations/github/components/Identity";
import * as f from "@/integrations/github/foundations/fixtures";
import s from "@/integrations/github/foundations/Primer.module.css";

const meta = preview.meta({ parameters: { layout: "padded" } });
export const CoAuthors = meta.story({
	render: () => (
		<div className={cn(s.base, s.group)}>
			<GitHubIdentity actor={f.author} /> and <GitHubIdentity actor={f.reviewer} /> committed
		</div>
	),
});
