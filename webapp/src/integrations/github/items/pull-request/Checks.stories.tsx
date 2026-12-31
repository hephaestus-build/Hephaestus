import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import * as f from "@/integrations/github/foundations/fixtures";
import { job, annotation } from "@/integrations/github/foundations/fixtures";
import { GitHubChecks } from "@/integrations/github/items/pull-request/Checks";

const checksExample = (r: Register) => (
	<GitHubChecks
		work={f.earlierPull}
		run={f.workflow}
		earlierRevision
		job={job}
		annotations={[annotation]}
		register={r}
	/>
);

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Trace a failed check from the workflow to the job log. */
export const Default = meta.story({
	render: () => checksExample("native"),
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("a53d2b1")).toBeVisible();
		await expect(canvas.getByText("Selected job").parentElement).toHaveTextContent("timetable");
		await expect(canvas.getByText("on line 42").parentElement).toHaveTextContent(
			"src/service-day.ts",
		);
		await userEvent.click(canvas.getByText("#691"));
		await expect(canvas.getByText("typecheck")).not.toBeVisible();
		await expect(canvas.getByText("Expected: Tuesday")).toBeVisible();
	},
});
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => checksExample("compact"),
});
