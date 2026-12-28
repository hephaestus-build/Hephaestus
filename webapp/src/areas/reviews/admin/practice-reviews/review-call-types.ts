import type { ReviewCost } from "@/api/types.gen";

export interface Place {
	path: string;
	line: number;
	endLine: number;
	quote: string;
	source: string;
	label?: string;
	change?: "added" | "removed" | "unchanged";
	by?: string;
	call?: string;
}

export interface Facts {
	read: { source: string; read: number; of: number; missed?: string[] }[];
	agents: { asked: number; failed: number };
	notCaptured: string[];
}

export interface Result {
	practice: string;
	person: string | null;
	outcome: "MET" | "NOT_MET" | "DOES_NOT_APPLY" | "COULD_NOT_DETERMINE";
	reason: string;
	problems?: {
		what: string;
		why?: string;
		severity: string;
		missing?: string;
		evidence: Place[];
	}[];
	evidence?: Place[];
	open?: { question: string; settledBy?: string }[];
}

export interface Call {
	id: string;
	parent?: string;
	kind: "AGENT" | "WORKFLOW";
	phase?: string;
	label?: string;
	model?: "quick" | "strong";
	effort?: string;
	status: "RUNNING" | "SUCCEEDED" | "FAILED" | "STOPPED";
	askedAt: string;
	startedAt?: string;
	endedAt?: string;
	asked:
		| { prompt: string; data?: unknown; parts: { title: string; paths: string[] }[] }
		| { workflow: string; practices: string[]; people: string[]; args?: unknown };
	answer?: unknown;
	failure?: { reason: string; message: string; at?: string };
	did?: { at: number; tool: string; on: string; failed?: true }[];
	refused?: { at: number; answer: unknown; reason: string }[];
	facts?: Facts;
	log?: { at: number; text: string }[];
	tokens?: number;
	practiceSlugs?: string[];
	attempt?: number;
	inputTokens?: number;
	outputTokens?: number;
	cachedTokens?: number;
	cost?: ReviewCost;
}

export interface CallNames {
	people: Readonly<Record<string, string>>;
	practices: Readonly<Record<string, string>>;
}
