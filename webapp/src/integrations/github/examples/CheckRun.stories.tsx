import { WorkflowIcon } from "@primer/octicons-react";
import { cn } from "cn";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { adapter } from "@/integrations/github/artwork";
import { State } from "@/integrations/github/components/State";
import { checks, suiteChecks } from "@/integrations/github/components/states";
import * as f from "@/integrations/github/foundations/fixtures";
import { GitHubCheckRun } from "@/integrations/github/items/pull-request/MergeBox";
import s from "@/integrations/github/foundations/Primer.module.css";

const checkRunExample = (r: Register) => <GitHubCheckRun run={f.failing[1]} register={r} />;

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Read the result of a specific required or optional check. */
export const Default = meta.story({ render: () => checkRunExample("native") });
export const Expected = meta.story({
	render: () => (
		<div className="grid gap-6">
			<GitHubCheckRun run={{ name: "CI / timetable", required: true, state: "EXPECTED" }} />
			<State state={checks.EXPECTED} />
		</div>
	),
});
export const States = meta.story({
	render: () => (
		<div className="grid gap-6">
			<State state={checks.REQUESTED} />
			<State state={checks.QUEUED} />
			<State state={checks.PENDING} />
			<State state={checks.WAITING} />
			<State state={checks.IN_PROGRESS} />
			<State state={checks.COMPLETED} />
			<State state={checks.SUCCESS} />
			<State state={checks.NEUTRAL} />
			<State state={checks.SKIPPED} />
			<State state={checks.CANCELLED} />
			<State state={checks.FAILURE} />
			<State state={checks.ACTION_REQUIRED} />
			<State state={checks.TIMED_OUT} />
			<State state={checks.STALE} />
		</div>
	),
});
export const Suite = meta.story({
	render: () => (
		<div className="grid gap-6">
			<div className={cn(s.base, s.box)}>
				<div className={cn(s.head, s.group)}>
					<WorkflowIcon />
					CI <State state={checks.FAILURE} />
				</div>
				{f.failing.slice(0, 2).map((run) => (
					<GitHubCheckRun key={run.name} run={run} />
				))}
			</div>
			<State state={suiteChecks.STARTUP_FAILURE} />
		</div>
	),
	play: async () => {
		await expect(adapter.state("scm.check_run", "STARTUP_FAILURE")).toBeUndefined();
		await expect(adapter.state("scm.check_suite", "STARTUP_FAILURE")?.label).toBe(
			"Startup failure",
		);
		await expect(adapter.state("scm.check_run", "EXPECTED")?.label).toBe("Expected");
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => checkRunExample("compact"),
});
