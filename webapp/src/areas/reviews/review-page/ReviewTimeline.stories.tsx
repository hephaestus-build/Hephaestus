import { useState, type ComponentProps } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import type { ReviewCall } from "@/api/types.gen";
import {
	agentCall,
	failedCall,
	workflowCall,
} from "@/areas/reviews/admin/practice-reviews/review-call-fixtures";
import { ReviewCallList } from "@/areas/reviews/admin/practice-reviews/ReviewCallList";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore, secondsAfter } from "@/stories/story-clock";
import { ReviewTimeline } from "./ReviewTimeline";

const areas = [
	"accounts",
	"api",
	"audit",
	"billing",
	"cache",
	"catalog",
	"delivery",
	"events",
	"exports",
	"imports",
	"jobs",
	"mail",
	"metrics",
	"orders",
	"payments",
	"profiles",
	"queue",
	"reports",
	"storage",
	"webhooks",
];
const files = [
	"adapter.ts",
	"client.ts",
	"fetch.ts",
	"handler.ts",
	"index.ts",
	"limits.ts",
	"policy.ts",
	"request.ts",
	"retry.ts",
	"timeout.ts",
];
const createdAt = minutesBefore(8);
const at = (s: number) => secondsAfter(createdAt, s);
function parallelCalls(count: number): ReviewCall[] {
	const calls: ReviewCall[] = [
		{
			...workflowCall,
			label: "review",
			phase: null,
			practiceSlugs: ["timeout", "explain"],
			askedAt: at(5),
			startedAt: at(5),
			endedAt: at(count > 10 ? 300 : 115),
		},
	];
	for (let i = 0; i < count; i += 1) {
		const group = Math.floor(i / 10);
		const start = 10 + group * 9;
		const parent = `workflow-${group}`;
		const practiceSlugs = [group % 2 === 0 ? "timeout" : "explain"];
		const area = areas[group] ?? "Others";
		if (i % 10 === 0) {
			calls.push({
				...workflowCall,
				id: parent,
				parentId: workflowCall.id,
				phase: "Practices",
				practiceSlugs,
				cost: { costUsd: "0.10", priced: true, includesUpperBound: false },
				label: `Check ${area}`,
				modelCalls: Math.min(count - i, 10),

				askedAt: at(start - 2),
				startedAt: at(start),
				endedAt: at(start + 100),
			});
		}
		calls.push({
			...(i === count - 1 ? failedCall : agentCall),
			id: `agent-${i}`,
			label: `Read ${area}/${files[i % 10] ?? "service.ts"}`,
			phase: "Check files",
			refusedAnswers: i === 2 ? 1 : 0,
			practiceSlugs,
			attempt: 0,
			inputTokens: 660 + i,
			outputTokens: 140,
			cachedTokens: 240,
			cost: null,
			parentId: parent,
			askedAt: at(start),
			startedAt: at(start + 1 + (i % 10)),
			endedAt: at(start + 38 + ((i * 11) % 60)),
		});
	}
	return calls;
}

const meta = preview.meta({
	component: ReviewTimeline,
	args: {
		createdAt,
		onSelect: fn(),
		practiceNames: { timeout: "Test the timeout", explain: "Explain the change" },
		workflows: [
			{
				name: "review",
				practiceSlugs: [],
				meta: { name: "Review the change", phases: [{ title: "Practices" }], models: [] },
			},
		],
	},
	parameters: { layout: "padded" },
});
export const OneAgent = meta.story({
	args: { calls: [agentCall], createdAt: agentCall.askedAt },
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
function Trace(args: ComponentProps<typeof ReviewTimeline>) {
	const [step, select] = useState(args.selected);
	const selected = args.calls.find((call) => call.id === step);
	return (
		<div className="space-y-4">
			<ReviewTimeline
				{...args}
				selected={step}
				onSelect={(id) => {
					select(id);
					args.onSelect(id);
				}}
			/>
			{selected && (
				<section aria-label="Selected step" className="space-y-2">
					<h3 className="text-sm font-medium">Selected step</h3>
					<ReviewCallList
						calls={[selected]}
						names={{ practices: args.practiceNames ?? {}, people: {} }}
					/>
				</section>
			)}
		</div>
	);
}
export const TwoHundredAgents = meta.story({
	args: {
		calls: parallelCalls(200),
		selected: "agent-199",
		firstStartedAt: at(4),
		completedAt: at(306),
	},
	render: (args) => <Trace {...args} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("5 min 6 s")).toBeVisible();
		await expect(
			canvas.getByRole("row", { name: /Read webhooks\/timeout\.ts · Failed/u }),
		).toBeVisible();
	},
});
export const Empty = meta.story({
	args: { calls: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("treegrid")).not.toBeInTheDocument();
	},
});
export const Phone = meta.story({
	args: { calls: parallelCalls(8) },
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async () => expectNoPageOverflow(),
});

export const SearchAcrossWorkflows = meta.story({
	args: { calls: parallelCalls(200) },
	play: async ({ canvas, userEvent, args }) => {
		const field = canvas.getByRole("searchbox", { name: "Find a step" });
		await userEvent.type(field, "queue/retry");
		await expect(canvas.getByText("1 matching step")).toBeVisible();
		await expect(canvas.getByRole("row", { name: /Check queue/u })).toBeVisible();
		await userEvent.click(canvas.getByRole("row", { name: /Read queue\/retry/u }));
		await expect(args.onSelect).toHaveBeenCalledWith("agent-168");
		await userEvent.clear(field);
		await userEvent.click(canvas.getByRole("button", { name: "Expand all" }));
		await userEvent.click(canvas.getByRole("button", { name: "Collapse all" }));
		await expect(canvas.queryByRole("row", { name: /Check queue/u })).toBeNull();
	},
});
export const WaitingForAnAgent = meta.story({
	args: {
		calls: [
			{ ...workflowCall, state: "RUNNING", startedAt: at(3), askedAt: at(2), endedAt: null },
			{
				...agentCall,
				askedAt: at(4),
				startedAt: null,
				endedAt: null,
				state: "RUNNING",
				modelCalls: 0,
				inputTokens: 0,
				outputTokens: 0,
				refusedAnswers: 0,
			},
		],
		active: true,
		firstStartedAt: at(1),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("row", { name: /Retry delay · Waiting/u })).toBeVisible();
	},
});
