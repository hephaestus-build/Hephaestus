import { cn } from "cn";
import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { GitHubLog } from "@/integrations/github/components/Diff";
import { job } from "@/integrations/github/foundations/fixtures";
import * as f from "@/integrations/github/foundations/fixtures";
import { GitHubJob } from "@/integrations/github/items/pull-request/Job";
import { GitHubCheckRun } from "@/integrations/github/items/pull-request/MergeBox";
import s from "@/integrations/github/foundations/Primer.module.css";

const jobExample = (r: Register) => <GitHubJob register={r} job={job} />;

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Follow the steps of a job to the failing command. */
export const Default = meta.story({ render: () => jobExample("native") });
export const FailedJob = meta.story({
	render: () => (
		<div className={cn(s.base, s.stack)}>
			<GitHubCheckRun run={f.failing[1]} />
			<GitHubLog log={f.log} />
		</div>
	),
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => jobExample("compact"),
});
