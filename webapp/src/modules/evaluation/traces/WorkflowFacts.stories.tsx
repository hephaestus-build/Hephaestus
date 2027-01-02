import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { workflowFacts } from "@/mocks/fixtures/review-records";
import { WorkflowFacts } from "./WorkflowFacts";

const meta = preview.meta({ component: WorkflowFacts, tags: ["autodocs"] });
const empty = { read: [], agents: { asked: 0, failed: 0 }, notCaptured: [] };
export const Empty = meta.story({ args: { facts: empty } });
export const Partial = meta.story({
	args: { facts: workflowFacts },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Read 38 of 40 files" }));
		await expect(canvas.getByText("src/clock.ts")).toBeVisible();
		await expect(canvas.getByText("src/queue.ts")).toBeVisible();
	},
});
export const OtherSources = meta.story({
	args: {
		facts: {
			...empty,
			read: [
				{ source: "docs.document.core", read: 1, of: 1 },
				{ source: "slack.conversation.thread", read: 4, of: 5 },
				{ source: "design.work.elements", read: 3, of: 3 },
			],
		},
	},
});
