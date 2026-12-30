import type { Pin, Ref, Some, Version } from "./review.ts";

export type Edit = { workflow: string; expectedVersion: string | null } & (
	| { op: "write"; files: Record<string, string> }
	| { op: "replace"; path: string; find: string; replacement: string }
	| { op: "restore"; version: string }
);
export type Saved =
	| { state: "saved"; version: Version; diff: Ref }
	| { state: "conflict"; current: Version | null };

export type Trial = { version: Version } & (
	| { mode: "probe"; pin: Pin; source: string }
	| { mode: "step" | "from"; sourceRun: string; path: string }
	| { mode: "fault"; sourceRun: string; path: string; originalOutput: Ref }
	| { mode: "full"; pin: Pin; caseId?: string }
);
export interface Comparison {
	before: string;
	after: string;
	criterion: string;
	evidence: Some<Ref>;
	regressions: readonly string[];
	limits: readonly string[];
}
export type Finding =
	| { status: "tested"; cases: readonly Comparison[]; limits: Some<string> }
	| { status: "repaired"; faultRun: string; fullRun: string; original: Comparison };
export type Setting = { workflow: string; revision: string } & (
	| { mode: "manual" }
	| {
			mode: "automatic";
			cases: Some<{ id: string; expectationVersion: string }>;
			requireRepair: boolean;
			maxCostUsd: string;
	  }
);
export type Adoption = {
	from: Version | null;
	to: Version;
	diff: Ref;
	at: string;
	limits: readonly string[];
} & (
	| { setting: Setting; actor: { admin: string }; runs: readonly string[] }
	| {
			setting: Extract<Setting, { mode: "automatic" }>;
			actor: { automatic: true };
			runs: Some<string>;
	  }
);
export interface Adopt {
	workflow: string;
	expectedSetting: string;
	expectedActive: string | null;
	version: string;
	runs: readonly string[];
}
export type Steering =
	| { state: "applied" | "waiting" }
	| { state: "replaced"; stoppedRun: string; newRun: string };
