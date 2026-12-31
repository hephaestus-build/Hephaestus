import { BlockedIcon } from "@primer/octicons-react";
import { cn } from "cn";
import preview from "#.storybook/preview";
import { GitHubReference } from "@/integrations/github/components/Reference";
import { issues } from "@/integrations/github/components/states";
import * as f from "@/integrations/github/foundations/fixtures";
import { GitHubHeading } from "@/integrations/github/items/pull-request/Work";
import s from "@/integrations/github/foundations/Primer.module.css";

const meta = preview.meta({ parameters: { layout: "padded" } });
export const Issue = meta.story({
	render: () => (
		<GitHubHeading
			work={{
				title: f.issue.title,
				reference: "#317",
				state: issues.OPEN,
				repository: f.repository,
			}}
		/>
	),
});
export const Dependencies = meta.story({
	render: () => (
		<div className={cn(s.base, s.group)}>
			<BlockedIcon />
			Blocked by <GitHubReference place={{ kind: "number", number: 320 }} />{" "}
			<bdi>{f.subIssues[2].title}</bdi>
		</div>
	),
});
