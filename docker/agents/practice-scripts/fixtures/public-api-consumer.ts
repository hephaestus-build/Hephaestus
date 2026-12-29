/** A frozen author consumer. Compile this file to check public members and accepted arguments. */
import {
	defineWorkflow,
	listWithin,
	UnratedError,
	type Assignment,
	type Candidate,
	type Citation,
	type EvidenceLocation,
	type Facts,
	type Omission,
	type Outcome,
	type PreparedContext,
	type Problem,
	type ReviewLead,
	type ReviewOptions,
	type Severity,
	type UnratedReason,
	type WorkflowContext,
	type WorkflowDefinition,
} from "@hephaestus/practice-scripts";
import {
	board,
	type BoardElement,
	type BoardEnd,
	type BoardTableView,
} from "@hephaestus/practice-scripts/board";
import { chat } from "@hephaestus/practice-scripts/chat";
import { docs } from "@hephaestus/practice-scripts/docs";
import {
	branchIssueReferences,
	checkableItems,
	dated,
	isTestPath,
	issueReferences,
	issueShape,
	languageOf,
	later,
	scm,
	subIssueRollup,
	type ChangeCommit,
	type ChangeView,
	type DiffFile,
	type FileTree,
	type GeneralComment,
	type LinkedWorkItem,
	type ReviewComment,
	type ReviewDecision,
	type ReviewThread,
	type ScmWork,
	type Site,
	type SiteOptions,
	type SiteRule,
	type SiteRules,
	type SitesOptions,
	type SourceFile,
} from "@hephaestus/practice-scripts/scm";

/** True only when both sides name the same members. */
type Same<A, B> = [A] extends [B] ? ([B] extends [A] ? true : false) : false;

/** What a read step gives to its callback, and what the kits take. */
type Reading = Parameters<Parameters<WorkflowContext["read"]>[1]>[0];

/** The members of a context: an added or removed member fails `tsc`. */
export const readingMembers: Same<
	keyof Reading,
	"kind" | "item" | "scope" | "origin" | "event" | "evidence"
> = true;
export const reviewOptionMembers: Same<
	keyof ReviewOptions,
	"leads" | "facts" | "directions" | "context" | "limitations"
> = true;
export const evidenceMembers: Same<keyof Reading["evidence"], "record" | "citeRecord"> = true;

/** Every exported type that the consumers below do not already use: removing or renaming one fails `tsc`. */
export type ExportedTypes = [
	EvidenceLocation,
	Facts,
	Omission,
	Outcome,
	PreparedContext,
	Problem,
	ReviewLead,
	Severity,
	UnratedReason,
	ChangeCommit,
	GeneralComment,
	LinkedWorkItem,
	ReviewComment,
	ReviewDecision,
	ReviewThread,
	Site,
	SiteOptions,
	SiteRule,
	SiteRules,
	SitesOptions,
];

export const workflowMembers: Same<
	keyof WorkflowContext,
	| "scope"
	| "origin"
	| "event"
	| "decide"
	| "workflow"
	| "input"
	| "assignments"
	| "read"
	| "review"
	| "each"
	| "log"
> = true;
export const workflow: WorkflowDefinition = defineWorkflow(async (ctx) => {
	const linked = await ctx.read("read-linked-issue", async (from) =>
		scm(from, "scm.pull_request").linkedIssues(),
	);
	await ctx.each(ctx.assignments, async (assignment: Assignment) => {
		const candidate: Candidate = await ctx.review("check-practice", assignment, {
			context: [{ label: "Linked issues", value: linked?.items.map((item) => item.title) ?? null }],
		});
		ctx.log(candidate.outcome);
	});
	const label = await ctx.workflow<string>("server-part", "lib/review-part.ts", { part: "server" });
	ctx.log(label);
});
export const childWorkflow: WorkflowDefinition = defineWorkflow(async (ctx) => {
	const input: unknown = ctx.input;
	return typeof input === "string" ? input : null;
});

/** A result that code decides without a review: the host measures its coverage. */
export const decided: WorkflowDefinition = defineWorkflow(async (ctx) => {
	const cited = await ctx.read("read-record", async (from) => {
		const record: { status: "FOUND"; text: string } | { status: "ABSENT" } =
			await from.evidence.record("metadata.json");
		if (record.status === "ABSENT") {
			throw new UnratedError("unavailable", listWithin(["The capture", "has no record"], 160, " "));
		}
		const citation: Citation = await from.evidence.citeRecord("metadata.json", 1, 2);
		return citation;
	});
	const problem: Problem = {
		severity: "MINOR",
		summary: "Too many changed files",
		explanation: "The record states the count.",
		citations: [cited],
		basis: { type: "state", explanation: "The pull request has this state." },
	};
	await ctx.each(ctx.assignments, async (assignment) => {
		await ctx.decide("check-size", assignment, {
			outcome: "NOT_MET",
			summary: "The change is too large",
			explanation: "The record counts the changed files.",
			citations: [],
			evidence: {},
			problems: [problem],
		});
	});
});

export async function consumeKits(ctx: Reading) {
	const thread = chat(ctx);
	const channel: string = thread.item.channel;
	const message = thread.item.messages[0];
	if (message) {
		const identity: string | null = message.accountId;
		void [identity, message.author, message.text, message.ts, message.edited];
	}
	const document = docs(ctx);
	const text: { status: "FOUND"; text: string } | { status: "ABSENT" } = await document.body();
	const citation: Citation = await document.cite(1, 2);
	const captured = board(ctx);
	const elements: readonly BoardElement[] = await captured.elements();
	const table: BoardTableView | null = await captured.table("8:1");
	const cell = table?.cellAt(0, 0);
	if (cell) {
		const cited: Citation = await captured.cite(cell.cell);
		void [cited, cell.row, cell.column, cell.inHeaderRow, cell.inHeaderColumn, cell.notes];
	}
	void [table?.rows, table?.columns, table?.cells, table?.unplaced];
	const connections = await captured.connectors();
	const ends: readonly BoardEnd[] = connections.flatMap(({ from, to }) => [from, to]);
	void [
		elements,
		ends,
		await captured.tree(),
		await captured.limitations(),
		captured.item.versionId,
	];
	const work: ScmWork<"scm.pull_request"> = scm(ctx, "scm.pull_request");
	const files: ReadonlyMap<string, DiffFile> = work.changedFiles();
	const sources: readonly SourceFile[] = await work.sources(
		({ path, language }) => !isTestPath(path) && language === "TypeScript",
	);
	const sites = await work.sites([{ kind: "test", label: "Test", test: /test/u }], {
		comments: true,
		overlap: "keep",
		enclosing: { scope: /Class/u, only: true },
		tests: true,
		listed: 2,
	});
	const { leads } = sites;
	const counts: ReadonlyMap<string, number> = sites.counts;
	void [
		channel,
		document.item.title,
		text,
		citation,
		files,
		sources,
		leads,
		counts,
		await work.commits(),
		await work.linkedIssues(),
		await work.inlineComments(),
		await work.conversationComments(),
		await work.reviewRecord(),
		await work.checks(),
	];
	for (const source of sources) {
		const added: boolean = source.isAdded(1);
		const found = source.sites([{ kind: "test", label: "Test", test: /test/u }]);
		const blocks: readonly { start: number; end: number }[] = source.blocks(/function/u);
		void [added, found, blocks];
	}
	const language: string | null = languageOf("src/example.ts");
	const references: number[] = branchIssueReferences("issue-42");
	const newer: boolean = later("2026-01-02", "2026-01-01");
	const knownDate: boolean = dated(undefined);
	void [
		language,
		references,
		newer,
		knownDate,
		issueReferences("team/other#7", {
			repository_full_name: "team/app",
			pr_url: "https://github.com/team/app/pull/1",
		}).elsewhere,
		checkableItems("- [x] Done"),
		issueShape({ title: "Task", body: null, labels: [] }),
		subIssueRollup({ sub_issues_total: 2, sub_issues_completed: 1, sub_issues_source: "provider" }),
	];
	if (work.head) {
		await consumeTree(work.head);
	}
	if (work.change) {
		await consumeChange(work.change);
	}
}

async function consumeTree(tree: FileTree) {
	const commit: string = tree.commit;
	const file = await tree.read("src/example.ts", { offsetLine: 2, maxLines: 20 });
	if (file.status === "FOUND") {
		const text: string = file.text;
		const truncated: boolean = file.truncated;
		void [text, truncated];
	}
	const { paths }: { paths: readonly string[] } = await tree.list("src/**");
	const matches = await tree.grep("pattern");
	const citation: Citation = await tree.cite("src/example.ts", 1, 2);
	void [commit, paths, matches, citation];
}

async function consumeChange(change: ChangeView) {
	const base: string = change.base;
	const head: string = change.head;
	const files: ReadonlyMap<string, DiffFile> = change.files;
	const citation: Citation = await change.cite("src/example.ts", "NEW", 1, 2);
	void [base, head, files, citation];
}
