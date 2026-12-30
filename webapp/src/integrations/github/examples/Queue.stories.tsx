import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";
import { summaryControls } from "@/stories/change-source-input";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Track a merge group while the queue verifies it. */
export const Default = meta.story({
	render: () => <Sample ids={[258]} />,
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("1 queued · 0 skipped")).toBeVisible();
		await expect(canvas.getByText("Position 1")).toBeVisible();
		await expect(canvas.getByText("jetty-fern")).toBeVisible();
		const sha = canvas.getByText("42ee394");
		await expect(sha).not.toBeVisible();
		const summary = summaryControls(userEvent, canvas.getByText("Merge group details"));
		await summary.click();
		await expect(sha).toBeVisible();
		await expect(canvas.getByText("Failing after 42s")).toBeVisible();
		await summary.pressEnter();
		await expect(sha).not.toBeVisible();
	},
});
export const Entry = meta.story({ render: () => <Sample ids={[37]} /> });
export const States = meta.story({ render: () => <Sample ids={[66, 67, 68, 69, 70, 71]} /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[258]} register="compact" />,
});
