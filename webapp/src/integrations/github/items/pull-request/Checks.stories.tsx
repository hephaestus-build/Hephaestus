import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Trace a failed check from the workflow to the job log. */
export const Default = meta.story({
	render: () => <Sample ids={[308]} />,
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
	render: () => <Sample ids={[308]} register="compact" />,
});
