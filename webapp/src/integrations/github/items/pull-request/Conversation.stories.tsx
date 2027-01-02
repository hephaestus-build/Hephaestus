import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Sample } from "@/integrations/github/foundations/Samples";
import { summaryControls } from "@/stories/change-source-input";

const meta = preview.meta({ parameters: { layout: "padded" } });

/** Read the description, reviews and merge requirements together. */
export const Default = meta.story({
	render: () => <Sample ids={[254]} />,
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText(/still a boundary case/u)).toBeVisible();
		const failing = canvas.getByText("Failing after 42s");
		const success = canvas.getByText("Successful in 18s");
		await expect(failing.compareDocumentPosition(success)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
		const summary = summaryControls(userEvent, canvas.getByText("1 failing check"));
		await summary.click();
		await expect(failing).not.toBeVisible();
		await expect(success).toBeVisible();
		await summary.pressEnter();
		await expect(failing).toBeVisible();
	},
});
export const FullTimeline = meta.story({
	render: () => <Sample ids={[271]} />,
	play: async ({ canvas }) => {
		const run = canvas.getByText("#692");
		const approval = canvas.getByText("The 00:20 and 03:00 cases both pass.");
		await expect(run.compareDocumentPosition(approval)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
		await expect(run.closest("div")?.parentElement).toHaveTextContent("8e9176a");
	},
});
export const Compact = meta.story({ render: () => <Sample ids={[266]} register="compact" /> });
export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: () => <Sample ids={[254]} register="compact" />,
});
