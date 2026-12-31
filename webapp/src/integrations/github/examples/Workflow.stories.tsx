import { cn } from "cn";
import preview from "#.storybook/preview";
import { GitHubCheckRun } from "@/integrations/github/items/pull-request/MergeBox";
import s from "@/integrations/github/foundations/Primer.module.css";

const meta = preview.meta({ parameters: { layout: "padded" } });
export const Job = meta.story({
	render: () => (
		<div className={cn(s.base, s.box)}>
			<div className={s.head}>timetable</div>
			{(
				[
					{ name: "Set up job", state: "SUCCESS", duration: "2s" },
					{ name: "Run service day tests", state: "FAILURE", duration: "40s" },
				] as const
			).map((step) => (
				<GitHubCheckRun key={step.name} run={step} />
			))}
		</div>
	),
});
