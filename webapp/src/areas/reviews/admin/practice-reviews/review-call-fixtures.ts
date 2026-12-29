import type {
	Asked,
	WorkflowFacts,
	Place,
	ReviewCall,
	ReviewCallDetail,
	ReviewCalls,
} from "@/api/types.gen";
import { minutesBefore, secondsAfter } from "@/stories/story-clock";

const ASKED = minutesBefore(30);

export function reviewCall(phase: string, overrides: Partial<ReviewCall> = {}): ReviewCall {
	const workflow = overrides.kind === "WORKFLOW";
	return {
		id: phase,
		key: null,
		parentId: null,
		attempt: 0,
		kind: "AGENT",
		practiceSlugs: [],
		phase,
		label: null,
		state: "SUCCEEDED",
		model: workflow ? null : "QUICK",
		modelName: workflow ? null : "Spruce",
		effort: workflow ? null : "LOW",
		askedAt: ASKED,
		startedAt: secondsAfter(ASKED, 3),
		endedAt: secondsAfter(ASKED, 44),
		modelCalls: workflow ? 0 : 1,
		inputTokens: workflow ? 0 : 8200,
		cachedTokens: 0,
		outputTokens: workflow ? 0 : 350,
		cost: null,
		refusedAnswers: 0,
		failureReason: null,
		contentState: "KEPT",
		...overrides,
	};
}

const issueCall = reviewCall("Check issue link", {
	id: "issue-link",
	parentId: "Check the change",
	phase: null,
	label: "Check issue link",
});
export const reviewCalls = [
	reviewCall("Check the change", {
		kind: "WORKFLOW",
		practiceSlugs: ["names-linked-issue", "says-how-to-verify"],
		endedAt: secondsAfter(ASKED, 86),
	}),
	issueCall,
	reviewCall("Check verification", {
		parentId: "Check the change",
		phase: null,
		label: "Check verification",
		model: "STRONG",
		effort: "HIGH",
	}),
];

export function callJournal(reviewId: string, calls: ReviewCall[] = reviewCalls): ReviewCalls {
	return { reviewId, contentState: "SHOWN", calls, workflows: [] };
}

export function callDetails(call: ReviewCall): ReviewCallDetail {
	return {
		...call,
		asked: null,
		answer: null,
		did: [],
		facts: null,
		places: [],
		refused: [],
		log: [],
		failure: null,
	};
}

export const workflowFacts: WorkflowFacts = {
	read: [
		{ source: "scm.pull-request.diff", read: 38, of: 40, missed: ["src/clock.ts", "src/queue.ts"] },
	],
	agents: { asked: 25, failed: 1 },
	notCaptured: ["12 pictures"],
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
export const callNames = {
	people: { "fox-7": "Copper Fox", "owl-2": "Snow Owl", "bee-5": "Blue Bee", "jay-3": "Sky Jay" },
	practices: {
		"explain-fix": "Explain the fix",
		"state-decision": "State the decision",
		"next-step": "Name the next step",
	},
};

const emptyQuestion: Asked = {
	prompt: null,
	workflow: null,
	people: [],
	practices: [],
	args: null,
	data: null,
	parts: [],
	truncated: false,
};
export const answeredCall = {
	...callDetails(issueCall),
	answer: { summary: "The change links issue 42." },
};
export const workflowCall: ReviewCallDetail = {
	...callDetails(
		reviewCall("Check the change", {
			kind: "WORKFLOW",
			id: "workflow",
			practiceSlugs: ["explain-fix"],
		}),
	),
	asked: {
		...emptyQuestion,
		workflow: "Check the change",
		people: ["fox-7"],
		practices: ["explain-fix"],
	},
	facts: workflowFacts,
};
export const agentCall: ReviewCallDetail = {
	...callDetails(
		reviewCall("Check files", {
			label: "Retry delay",
			id: "delay",
			parentId: "workflow",
			refusedAnswers: 1,
		}),
	),
	asked: {
		...emptyQuestion,
		prompt: "What happens after a timeout?",
		data: { attempts: 2 },
		parts: [{ title: "Retry policy", paths: ["src/delay.ts"] }],
	},
	answer: { reason: "The next attempt waits.", evidence: quotedLines },
	did: [{ at: ASKED.getTime(), tool: "Read", on: "src/delay.ts" }],
	refused: [{ at: ASKED.getTime(), answer: "It waits.", reason: "The answer has no quote." }],
	log: [{ at: ASKED.getTime(), text: "Checked the delay." }],
};
export const failedCall: ReviewCallDetail = {
	...callDetails(
		reviewCall("Check files", {
			label: "Queue",
			id: "queue",
			parentId: "workflow",
			state: "FAILED",
			failureReason: "TIME",
		}),
	),
	failure: { reason: "TIME", message: "The queue did not respond.", at: "workflow.ts:18:4" },
};
export const runningCall = callDetails(
	reviewCall("Summarize", { parentId: "workflow", state: "RUNNING", endedAt: null }),
);
export const phasedCalls = [workflowCall, agentCall, failedCall, runningCall];
export const nestedCalls = [
	workflowCall,
	{
		...workflowCall,
		id: "child",
		parentId: "workflow",
		phase: "Inspect",
		label: "Check retry policy",
	},
	{ ...agentCall, parentId: "child" },
];
export const longCalls = [
	workflowCall,
	...Array.from({ length: 198 }, (_, i) => ({
		...agentCall,
		id: String(i),
		label: `File ${i + 1}`,
	})),
	failedCall,
];
export const threadCall: ReviewCallDetail = {
	...callDetails(
		reviewCall("Read the thread", {
			kind: "WORKFLOW",
			practiceSlugs: ["state-decision", "next-step"],
		}),
	),
	asked: {
		...emptyQuestion,
		workflow: "Read the thread",
		practices: ["state-decision", "next-step"],
		people: ["owl-2", "bee-5", "jay-3"],
	},
	answer: [
		{
			practice: "state-decision",
			person: "owl-2",
			outcome: "MET",
			reason: "The decision is clear.",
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
		{
			practice: "state-decision",
			person: "bee-5",
			outcome: "MET",
			reason: "The reply confirms the decision.",
		},
	],
};
