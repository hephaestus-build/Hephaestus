import preview from "#.storybook/preview";
import { GuideSample } from "@/integrations/gitlab/foundations/Lifecycle/GuideSample";

import { expect } from "storybook/test";
import { failed, passed } from "@/integrations/gitlab/foundations/Lifecycle/examples";
import { GitLabTests } from "./Tests";

// Compare test results and duration by job.
const meta = preview.meta({ parameters: { layout: "padded" } });
export const Default = meta.story({
	render: () => <GuideSample id="GL-225" />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("97.37% success rate")).toBeVisible();
		await expect(canvas.getByRole("rowheader", { name: "search:unit" })).toBeVisible();
		await expect(canvas.queryByText("Newly failed tests")).toBeNull();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => <GuideSample id="GL-225" register="compact" />,
});

export const SkippedTests = meta.story({
	render: () => (
		<GitLabTests
			pipeline={failed}
			register="native"
			report={{
				passed: 6,
				failed: 1,
				errors: 1,
				skipped: 2,
				duration: "5.70s",
				jobs: [
					{ name: "search:unit", passed: 3, failed: 1, errors: 1, skipped: 0, duration: "1.20s" },
					{ name: "search:e2e", passed: 3, failed: 0, errors: 0, skipped: 2, duration: "4.50s" },
				],
			}}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("75% success rate")).toBeVisible();
		await expect(canvas.getByText("10 tests")).toBeVisible();
	},
});
export const AllSkipped = meta.story({
	render: () => (
		<GitLabTests
			pipeline={passed}
			register="compact"
			report={{
				passed: 0,
				failed: 0,
				errors: 0,
				skipped: 2,
				duration: "0.00ms",
			}}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("0% success rate")).toBeVisible();
		await expect(canvas.queryByRole("table")).toBeNull();
	},
});
