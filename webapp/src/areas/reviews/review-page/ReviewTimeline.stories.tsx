import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import {
	agentCall,
	failedCall,
	workflowCall,
} from "@/areas/reviews/admin/practice-reviews/review-call-fixtures";
import type { Call } from "@/areas/reviews/admin/practice-reviews/review-call-types";
import { reviewSteps } from "@/areas/reviews/admin/practice-reviews/review-step-fixtures";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore, secondsAfter } from "@/stories/story-clock";
import { ReviewTimeline } from "./ReviewTimeline";

const createdAt = minutesBefore(8);
const at = (s: number) => secondsAfter(createdAt, s).toISOString();
function parallelCalls(count: number): Call[] {
	const calls: Call[] = [
		{ ...workflowCall, facts: undefined, askedAt: at(0), startedAt: at(4), endedAt: at(300) },
	];
	for (let i = 0; i < count; i += 1) {
		const group = Math.floor(i / 10);
		const start = 10 + group * 9;
		const parent = `workflow-${group}`;
		if (i % 10 === 0) {
			calls.push({
				...workflowCall,
				id: parent,
				parent: workflowCall.id,
				label: `Check package ${group + 1}`,
				facts: undefined,
				askedAt: at(start - 2),
				startedAt: at(start),
				endedAt: at(start + 100),
			});
		}
		calls.push({
			...(i === count - 1 ? failedCall : agentCall),
			id: `agent-${i}`,
			label: `Read file ${i + 1}`,
			practiceSlugs: [i % 2 === 0 ? "Test the timeout" : "Explain the change"],
			attempt: 0,
			inputTokens: 660 + i,
			outputTokens: 140,
			cachedTokens: 240,
			cost: { costUsd: "0.01", priced: true, includesUpperBound: false },
			parent,
			askedAt: at(start),
			startedAt: at(start + 1 + (i % 10)),
			endedAt: at(start + 38 + ((i * 11) % 60)),
		});
	}
	return calls;
}

const meta = preview.meta({
	component: ReviewTimeline,
	args: { createdAt, onSelect: fn() },
	parameters: { layout: "padded" },
});
export const OneAgent = meta.story({
	args: { calls: [agentCall] },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("row", { name: /Retry delay/u }));
		await expect(args.onSelect).toHaveBeenCalledWith(agentCall.id);
	},
});
export const EightAgents = meta.story({
	args: { calls: parallelCalls(8), selected: "agent-2" },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "First failure" }));
		await expect(args.onSelect).toHaveBeenCalledWith("agent-7");
	},
});
export const TwoHundredAgents = meta.story({
	args: { calls: parallelCalls(200), selected: "agent-199" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("row", { name: /Read file 200 · Failed/u })).toBeVisible();
	},
});
export const Steps = meta.story({ args: { steps: reviewSteps, createdAt: minutesBefore(30) } });
export const Empty = meta.story({
	args: { steps: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("treegrid")).not.toBeInTheDocument();
	},
});
export const Phone = meta.story({
	args: { calls: parallelCalls(8) },
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async () => expectNoPageOverflow(),
});
