import type { EvidencePiece } from "@/api/types.gen";
import type { Outcome } from "@/components/practice-vocabulary/outcome-defs";
import { exampleReference } from "@/stories/integrations/test-data";
import { minutesBefore, STORY_NOW } from "@/stories/story-clock";
import {
	reviewCost,
	type Check,
	type LiveReviewData,
	type Problem,
	type ReviewState,
	type RunStep,
	type Span,
	type StepKind,
	type StepState,
	type WorkflowRun,
	type WorkPart,
} from "./live-review";

// Stories only: one invented review of one invented pull request, cut at a moment of its run.

const TOOLS = {
	github: {
		origin: { provider: "GITHUB", host: "git.harbor.example" },
		label: "#93",
		url: "https://git.harbor.example/harbor/timetable/pull/93",
		place: "harbor/timetable",
		partsLabel: "Files changed",
		version: "Commit c86e439",
		history: "First found in commit 4c1d9e0 · Still present in c86e439",
		continued: "Continues its run on commit 4c1d9e0 · 1 step reused",
	},
	gitlab: {
		origin: { provider: "GITLAB", host: "forge.harbor.example" },
		label: "!28",
		url: "https://forge.harbor.example/harbor/timetable/-/merge_requests/28",
		place: "harbor/timetable",
		partsLabel: "Changes",
		version: "Version 4",
		history: "First found in version 2 · Still present in version 4",
		continued: "Continues its run on version 3 · 1 step reused",
	},
} as const;
export type ExampleTool = keyof typeof TOOLS;

const SOURCE = "packages/timetable/src/overnight.ts";
const TEST = "packages/timetable/src/overnight.test.ts";

interface Plan {
	id: string;
	name: string;
	kind: StepKind;
	/** Seconds after the start of the review. */
	from: number;
	to: number;
	model?: readonly [number, number][];
	note?: string;
	reused?: boolean;
	steps?: Plan[];
}

function check(id: string, name: string, from: number, to: number): Plan & { steps: Plan[] } {
	const split = from + Math.round((to - from) * 0.35);
	return {
		id,
		name,
		kind: "step",
		from,
		to,
		model: [[split, to - 1]],
		steps: [
			{ id: `${id}/source`, name: "Read sources", kind: "read", from, to: split },
			{
				id: `${id}/judge`,
				name: "Check the practice",
				kind: "model",
				from: split,
				to,
				model: [[split, to - 1]],
			},
		],
	};
}

const DEFAULT_CHECKS = [
	check("explain", "Explain the change", 10, 46),
	check("small", "Keep changes small", 10, 38),
	check("names", "Name methods clearly", 10, 71),
	check("missing", "Handle missing values", 10, 118),
	check("failure", "Test the failure path", 10, 96),
	check("personal", "Protect personal data", 10, 154),
	check("docs", "Document public methods", 10, 52),
	check("atomic", "Keep updates atomic", 10, 139),
];
const TEST_CHECKS = [
	check("failure", "Test the failure path", 64, 171),
	check("independent", "Keep tests independent", 64, 122),
	check("edges", "Cover edge cases", 64, 148),
];

const PLANS: { id: string; name: string; version: number; steps: Plan[] }[] = [
	{
		id: "default",
		name: "Default",
		version: 7,
		steps: [
			{ id: "source", name: "Read the work", kind: "read", from: 0, to: 10, note: "9 parts" },
			{
				id: "targets",
				name: "Check practices",
				kind: "parallel",
				from: 10,
				to: 154,
				steps: DEFAULT_CHECKS,
			},
			{
				id: "feedback",
				name: "Write the feedback",
				kind: "model",
				from: 154,
				to: 176,
				model: [[155, 175]],
			},
		],
	},
	{
		id: "tests",
		name: "Tests and failure paths",
		version: 3,
		steps: [
			{ id: "source", name: "Read the changed tests", kind: "read", from: 2, to: 4, reused: true },
			{
				id: "paths",
				name: "Find the failure paths",
				kind: "model",
				from: 4,
				to: 64,
				model: [
					[6, 31],
					[40, 62],
				],
				note: "Round 2",
			},
			{
				id: "targets",
				name: "Check practices",
				kind: "parallel",
				from: 64,
				to: 171,
				steps: TEST_CHECKS,
			},
		],
	},
];

const OUTCOMES: Record<string, Outcome> = {
	"default/explain": "MET",
	"default/small": "MET",
	"default/names": "MET",
	"default/missing": "NOT_MET",
	"default/failure": "MET",
	"default/personal": "MET",
	"default/docs": "DOES_NOT_APPLY",
	"default/atomic": "MET",
	"tests/failure": "NOT_MET",
	"tests/independent": "MET",
	"tests/edges": "MET",
};

const SUMMARIES: Record<string, string> = {
	"default/missing": "A trip with no arrival time counts as an overnight trip.",
	"default/failure":
		"The change adds a test for a departure before midnight that arrives after it.",
	"tests/failure":
		"No test makes the comparison fail: every case has an arrival after the departure.",
	"default/docs": "The change adds no public method.",
};

export interface ExampleOptions {
	tool?: ExampleTool;
	/** Seconds after the start at which the page looks at the review. Absent after its end. */
	at?: number;
	state?: ReviewState;
	/** Every practice is met. */
	allMet?: boolean;
	/** The step that failed, as `run/step`. */
	failed?: string;
	/** The review read a part of the work only. */
	partial?: boolean;
	/** The reader sees no cost. */
	member?: boolean;
	/** The tool did not confirm the comment of the review. */
	unconfirmed?: boolean;
}

function evidence(tool: ExampleTool): EvidencePiece {
	const { origin, label } = TOOLS[tool];
	const repository = exampleReference({
		...origin,
		kind: "scm.repository",
		id: "4",
		title: "harbor/timetable",
	});
	return {
		kind: "DIFF",
		lines: [],
		source: exampleReference({
			...origin,
			kind: "scm.pull_request",
			id: label.slice(1),
			nativeLabel: label,
			place: repository,
		}),
		path: SOURCE,
		side: "NEW",
		startLine: 43,
		endLine: 43,
		hunk: "@@ -42,3 +42,3 @@\n export function overnight(arrival, departure) {\n-  return arrival === departure;\n+  return arrival <= departure;\n }",
		version: "c86e43937220ed42281582a92f2ea31f56644138",
		omissions: [],
	};
}

export function exampleReview({
	tool = "github",
	at,
	state,
	allMet = false,
	failed,
	partial = false,
	member = false,
	unconfirmed = false,
}: ExampleOptions = {}): LiveReviewData {
	const words = TOOLS[tool];
	const length = 176;
	const started = at === undefined ? minutesBefore(42).getTime() : STORY_NOW - at * 1000;
	const cut = at ?? length;
	const time = (seconds: number) => started + seconds * 1000;
	const priced = !member && state !== "queued";

	const stateOf = (key: string, plan: Plan): StepState => {
		if (failed === key) {
			return "failed";
		}
		if (plan.to <= cut) {
			return plan.reused === true ? "reused" : "finished";
		}
		if (plan.from < cut) {
			return state === "stopped" ? "stopped" : "running";
		}
		return state === "stopped" ? "stopped" : "queued";
	};
	// A failed step fails the check that holds it, and the steps after it in that check do not run.
	// Each practice closes on its own: the other checks and the steps after the checks go on.
	const build = (run: string, plans: Plan[], lost: boolean, sequence: boolean): RunStep[] => {
		let broken = lost;
		const built: RunStep[] = [];
		for (const plan of plans) {
			const key = `${run}/${plan.id}`;
			const steps = plan.steps && build(run, plan.steps, broken, plan.kind !== "parallel");
			let own = stateOf(key, plan);
			if (broken) {
				own = "skipped";
			} else if (
				plan.kind !== "parallel" &&
				steps?.some((step) => step.state === "failed") === true
			) {
				own = "failed";
			}
			if (own === "failed" && sequence) {
				broken = true;
			}
			const ended = own === "finished" || own === "reused" || own === "failed";
			const began = plan.from < cut && own !== "skipped";
			let end: number | undefined;
			if (ended) {
				end = plan.to;
			} else if (state === "stopped") {
				end = cut;
			}
			const span: Span | undefined = began
				? {
						start: time(plan.from),
						end: end === undefined ? undefined : time(Math.min(end, cut)),
						model: plan.model
							?.filter(([from]) => from < cut)
							.map(([from, to]) => ({ start: time(from), end: time(Math.min(to, cut)) })),
					}
				: undefined;
			const done = steps?.filter((step) => step.state === "finished").length;
			let { note } = plan;
			if (plan.kind === "parallel" && steps && done !== undefined) {
				note = `${done} of ${steps.length}`;
			} else if (partial && key === "default/source") {
				note = "9 of 10 parts";
			}
			built.push({
				id: plan.id,
				name: plan.name,
				kind: plan.kind,
				state: own,
				span,
				note,
				reason: failed === key ? "The time limit was reached." : undefined,
				steps,
			});
		}
		return built;
	};

	const runs = PLANS.map((plan): WorkflowRun => {
		const steps = build(plan.id, plan.steps, false, true);
		const states = new Set(flat(steps).map((step) => step.state));
		const first = Math.min(...plan.steps.map((step) => step.from));
		const last = Math.max(...plan.steps.map((step) => step.to));
		let runState: StepState = "finished";
		// A failed check does not fail its workflow run. Only a step of the run itself does.
		if (steps.some((step) => step.state === "failed")) {
			runState = "failed";
		} else if (states.has("running")) {
			runState = "running";
		} else if (states.has("stopped")) {
			runState = "stopped";
		} else if (states.has("queued")) {
			runState = "queued";
		}
		const open = runState === "running" || runState === "queued";
		const share = Math.min(1, Math.max(0, (cut - first) / (last - first)));
		// A run with no model call yet has no cost to show. The second workflow has a call without a price.
		let cost: WorkflowRun["cost"];
		if (priced && share > 0) {
			cost = plan.id === "tests" ? null : 0.01 + 0.3 * share;
		}
		return {
			id: plan.id,
			name: plan.name,
			version: member ? undefined : plan.version,
			state: state === "queued" ? "queued" : runState,
			reason: runState === "failed" ? "The time limit was reached." : undefined,
			span:
				state === "queued" || first >= cut
					? undefined
					: { start: time(first), end: open ? undefined : time(Math.min(last, cut)) },
			cost,
			tokens: Math.round((plan.id === "default" ? 48_200 : 21_900) * share),
			continued: plan.id === "tests" ? words.continued : undefined,
			steps: state === "queued" ? [] : steps,
		};
	});

	const problems: Record<string, Problem[]> = {
		"default/missing": [
			{
				id: "p1",
				summary: "A trip with no arrival time counts as an overnight trip.",
				nextStep: "Return false when the arrival is missing, and add that case to the tests.",
				part: SOURCE,
				place: "overnight.ts · Line 43",
				evidence: evidence(tool),
				history: words.history,
			},
		],
		"tests/failure": [
			{
				id: "p2",
				summary: "No test covers a departure after the arrival on the same day.",
				nextStep: "Add a case where the train leaves at 23:10 and the stored arrival is 22:50.",
				part: TEST,
				place: "overnight.test.ts · Line 18",
				evidence: {
					kind: "QUOTE",
					quote: 'it("crosses midnight", () => expect(overnight("00:04", "23:57")).toBe(true));',
					omissions: [],
				},
			},
		],
	};

	const checks =
		state === "queued"
			? []
			: runs.flatMap((run) =>
					(run.steps.find((step) => step.id === "targets")?.steps ?? []).map((step): Check => {
						const key = `${run.id}/${step.id}`;
						const done = step.state === "finished";
						let outcome = done ? OUTCOMES[key] : undefined;
						if (outcome !== undefined && allMet && outcome !== "DOES_NOT_APPLY") {
							outcome = "MET";
						}
						if (done && partial && key === "default/personal") {
							outcome = "COULD_NOT_DETERMINE";
						}
						let summary: string | undefined;
						if (outcome === "COULD_NOT_DETERMINE") {
							summary =
								"The seed file with passenger rows did not load, so the review could not see whether it holds real names.";
						} else if (done && !(outcome === "MET" && allMet)) {
							summary = SUMMARIES[key];
						}
						let reason: string | undefined;
						if (step.state === "failed" || step.state === "skipped") {
							reason = "The time limit was reached.";
						} else if (step.state === "stopped") {
							reason = "The review was canceled before this check ended.";
						}
						return {
							id: key,
							run: run.id,
							practice: step.id,
							practiceName: step.name,
							state: step.state,
							outcome,
							summary,
							reason,
							problems: outcome === "NOT_MET" ? (problems[key] ?? []) : [],
							step: step.id,
						};
					}),
				);

	const parts: WorkPart[] = [
		{ id: "description", label: "Description", coverage: "read" },
		{ id: "discussion", label: "Conversation · 6 comments", coverage: "read" },
		{ id: SOURCE, label: SOURCE, added: 18, removed: 4, coverage: "read" },
		{ id: TEST, label: TEST, added: 41, removed: 2, coverage: "read" },
		{
			id: "board",
			label: "packages/timetable/src/board/ArrivalBoard.tsx",
			added: 12,
			removed: 7,
			coverage: "read",
		},
		{
			id: "format",
			label: "packages/timetable/src/board/format-date.ts",
			added: 9,
			removed: 0,
			coverage: "read",
		},
		{ id: "readme", label: "packages/timetable/README.md", added: 6, removed: 1, coverage: "read" },
		{
			id: "lines",
			label: "packages/timetable/fixtures/night-lines.json",
			added: 1280,
			removed: 0,
			coverage: "partial",
			reason: "Lines 1–400 of 1,280",
		},
		{
			id: "lock",
			label: "pnpm-lock.yaml",
			added: 212,
			removed: 180,
			coverage: "notRead",
			reason: "Generated file",
		},
	];
	if (partial) {
		parts.splice(7, 0, {
			id: "seed",
			label: "packages/timetable/fixtures/seed-passengers.sql",
			added: 96,
			removed: 0,
			coverage: "unavailable",
			reason: `${tool === "github" ? "GitHub" : "GitLab"} did not return this file`,
		});
	}

	const repository = exampleReference({
		...words.origin,
		kind: "scm.repository",
		id: "4",
		title: words.place,
	});
	const ended = at === undefined || state === "stopped";
	return {
		work: exampleReference({
			...words.origin,
			kind: "scm.pull_request",
			id: words.label.slice(1),
			nativeLabel: words.label,
			url: words.url,
			title: "Show both dates on overnight trips",
			place: repository,
			state: { code: "OPEN", name: "Open" },
		}),
		version: words.version,
		startedBy: {
			cause: "Started by a push from",
			person: exampleReference({
				...words.origin,
				kind: "person",
				id: "lena",
				nativeLabel: "lena",
				title: "Lena Okafor",
			}),
		},
		state: state ?? (at === undefined ? "finished" : "running"),
		reason: state === "queued" ? "2 reviews are ahead of this one." : undefined,
		unconfirmed: unconfirmed
			? [
					{
						id: "w-3f",
						problems: checks.flatMap((item) => item.problems.map((problem) => problem.summary)),
					},
				]
			: undefined,
		queuedAt: new Date(started - 21_000),
		startedAt: state === "queued" ? undefined : new Date(started),
		endedAt: ended && state !== "queued" ? new Date(time(Math.min(cut, length))) : undefined,
		...(priced ? reviewCost(runs) : {}),
		tokens: runs.reduce((sum, run) => sum + (run.tokens ?? 0), 0),
		runs,
		checks,
		partsLabel: words.partsLabel,
		parts: state === "queued" ? [] : parts,
	};
}

function flat(steps: readonly RunStep[]): RunStep[] {
	return steps.flatMap((step) => [step, ...flat(step.steps ?? [])]);
}
