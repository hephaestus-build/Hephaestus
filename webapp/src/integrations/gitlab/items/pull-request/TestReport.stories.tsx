import preview from "#.storybook/preview";
import { failedTest } from "@/integrations/gitlab/foundations/Lifecycle/examples";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";
import { GitLabTestReport } from "./TestReport";

// Compare failures with the target branch when the baseline exists.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({ render: () => <GuideSample id="GL-187" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-187" register="compact" />,
});
export const NoBaseline = meta.story({ render: () => <GuideSample id="GL-188" /> });

export const Resolved = meta.story({
	render: () => (
		<GitLabTestReport
			register="native"
			report={{
				total: 38,
				passed: 38,
				baseline: "main",
				changes: [
					{ name: failedTest.name, file: failedTest.file, job: failedTest.job, result: "resolved" },
				],
			}}
		/>
	),
});
export const MixedFailures = meta.story({
	render: () => (
		<GitLabTestReport
			register="native"
			report={{
				total: 38,
				passed: 36,
				baseline: "main",
				changes: [
					{ ...failedTest, result: "existing" },
					{
						name: "loads index",
						job: "search:e2e",
						file: "search/load.test.ts",
						message: "Timeout after 5s",
						result: "error",
					},
				],
			}}
		/>
	),
});
