import { minutesBefore } from "@/stories/story-clock";
import type { Call, Facts, Place, Result } from "./review-call-types";

export const workflowFacts: Facts = {
	read: [
		{ source: "scm.pull-request.diff", read: 38, of: 40, missed: ["src/clock.ts", "src/queue.ts"] },
	],
	agents: { asked: 25, failed: 1 },
	notCaptured: ["12 pictures"],
};
const times = {
	askedAt: minutesBefore(8).toISOString(),
	startedAt: minutesBefore(7).toISOString(),
	endedAt: minutesBefore(2).toISOString(),
};
export const workflowCall: Call = {
	id: "workflow",
	kind: "WORKFLOW",
	...times,
	status: "SUCCEEDED",
	asked: {
		workflow: "Check the change",
		practices: ["explain-fix"],
		people: ["fox-7"],
		args: { branch: "clock" },
	},
};
export const quotedLines: Place[] = (["added", "removed", "unchanged"] as const).map(
	(change, index) => ({
		change,
		source: "scm.pull-request.diff",
		path: "src/delay.ts",
		line: 4 + index,
		endLine: 4 + index,
		quote: { added: "return retryAfter;", removed: "return 0;", unchanged: "}" }[change],
		by: index === 2 ? undefined : "fox-7",
		call: "delay",
	}),
);
export const agentCall: Call = {
	id: "delay",
	parent: "workflow",
	kind: "AGENT",
	phase: "Check files",
	label: "Retry delay",
	model: "quick",
	effort: "low",
	...times,
	status: "SUCCEEDED",
	asked: {
		prompt: "What happens after a timeout?",
		data: { attempts: 2 },
		parts: [{ title: "Retry policy", paths: ["src/delay.ts"] }],
	},
	answer: { reason: "The next attempt waits.", evidence: quotedLines },
	did: [{ at: minutesBefore(6).getTime(), tool: "Read", on: "src/delay.ts" }],
	refused: [
		{ at: minutesBefore(5).getTime(), answer: "It waits.", reason: "The answer has no quote." },
	],
	log: [{ at: minutesBefore(4).getTime(), text: "Checked the delay." }],
	tokens: 1890,
};
export const failedCall: Call = {
	id: "queue",
	parent: "workflow",
	kind: "AGENT",
	phase: "Check files",
	label: "Queue",
	model: "strong",
	...times,
	status: "FAILED",
	asked: { prompt: "Check the queue.", parts: [] },
	did: [{ at: minutesBefore(3).getTime(), tool: "Read", on: "src/queue.ts", failed: true }],
	failure: { reason: "TIME", message: "The call reached its time limit.", at: "workflow.ts:18:4" },
};
export const runningCall: Call = {
	id: "summary",
	parent: "workflow",
	kind: "AGENT",
	phase: "Summarize",
	status: "RUNNING",
	askedAt: minutesBefore(1).toISOString(),
	startedAt: minutesBefore(1).toISOString(),
	asked: { prompt: "Summarize the findings.", parts: [] },
};
export const reviewCalls: Call[] = [
	{ ...workflowCall, status: "RUNNING", endedAt: undefined },
	agentCall,
	failedCall,
	runningCall,
];
export const longCalls: Call[] = [
	workflowCall,
	...Array.from({ length: 198 }, (_, i) => ({
		...agentCall,
		id: String(i),
		label: `File ${i + 1}`,
		answer: "Checked.",
	})),
	failedCall,
];
export const threadResults: Result[] = [
	{
		practice: "state-decision",
		person: "owl-2",
		outcome: "MET",
		reason: "The message names the decision.",
		evidence: [
			{
				source: "slack.conversation.thread",
				path: "thread",
				line: 1,
				endLine: 1,
				quote: "We will retry once.",
				by: "owl-2",
			},
		],
	},
];
export const threadCalls: [Call] = [
	{
		...workflowCall,
		asked: {
			workflow: "Read the thread",
			practices: ["state-decision", "next-step"],
			people: ["owl-2", "bee-5", "jay-3"],
		},
		facts: {
			read: [{ source: "slack.conversation.thread", read: 3, of: 3 }],
			agents: { asked: 0, failed: 0 },
			notCaptured: [],
		},
		answer: threadResults,
	},
];

export const callNames = {
	people: { "fox-7": "Copper Fox", "owl-2": "Snow Owl", "bee-5": "Blue Bee", "jay-3": "Sky Jay" },
	practices: {
		"explain-fix": "Explain the fix",
		"state-decision": "State the decision",
		"next-step": "Name the next step",
	},
};
export const nestedCalls: Call[] = [
	workflowCall,
	{
		...workflowCall,
		id: "child",
		parent: workflowCall.id,
		phase: "Inspect",
		label: "Check retry policy",
	},
	{ ...agentCall, parent: "child" },
];
