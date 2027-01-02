import { screen, within, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeAll, expect, it, vi } from "vitest";
import { z } from "zod";
import type { FeedbackPlanEntry, RunEvent, RunSummary } from "@/api/types.gen";
import closed from "@/areas/reviews/workflows/admin/closed-issue.fixture.json";
import graph from "@/areas/reviews/workflows/admin/default.fixture.json";
import { problemType } from "@/lib/problem-detail";
import { reviewDetail } from "@/mocks/fixtures/review-records";
import { server } from "@/mocks/server";
import { FakeEventSource } from "@/test/fake-event-source";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";
import { reviewHandlers } from "./practices/reviews/-reviews-server";

const root = "/w/acme/admin/runs";
const run = "9449e7ad-c954-4f34-8397-0ec7575a92bd";
const review = reviewDetail();
const route = `${root}/${review.id}/${run}`;
const memberRun = `/w/acme/my-reviews/${review.id}/runs/${run}`;
const personalRun = `*/workspaces/acme/my-reviews/${review.id}/runs/${run}`;
const start = new Date("2026-03-21T08:20:00.000Z");
const end = new Date("2026-03-21T08:20:03.000Z");
const summary = {
	run,
	kind: "review",
	reviewId: review.id,
	workflow: "default",
	version: "420",
	state: "finished",

	queuedAt: start,
	startedAt: start,
	lastProgressAt: end,
	endedAt: end,
	position: 2,
	attempts: 1,
	costUsd: 0.03,
} satisfies RunSummary;
beforeAll(async () => {
	await loadRouteCode(root, route, memberRun);
	// The live page loads these two outside the route chunks: the record when a reader opens a check
	// or step, and the form when the reader reaches for its button.
	await import("@/app/reviews/LiveReviewRecordContainer");
	await import("@/areas/reviews/runs/live-review/RepeatQuestionDialog");
}, ROUTE_RENDER_WAIT.timeout);
it("omits private turns even if the response contains them", async () => {
	server.use(
		http.get("*/workspaces/acme/runs", () =>
			HttpResponse.json({
				page: 0,
				totalPages: 1,
				totalElements: 3,
				content: [
					summary,
					{ ...summary, run: "calibration", kind: "calibration" },
					{
						...summary,
						kind: "personal",
						run: "other",
						reason: "Personal words",
						workflow: "Private workflow",
						conversation: "Private conversation",
					},
				],
			}),
		),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter(root);
	const table = within(
		await screen.findByRole("table", { name: "Latest runs" }, ROUTE_RENDER_WAIT),
	);
	expect(table.getAllByRole("row")).toHaveLength(2);
	expect(table.queryByText(/Hephaestus activity|Calibration/u)).toBeNull();
	expect(table.queryByText(/Personal words|Private workflow|Private conversation/u)).toBeNull();
	expect(table.getByRole("link", { name: "Open Run" }).getAttribute("href")).toBe(route);
});
it("names each kind of run, and shows no end, no price and no link that a run does not have", async () => {
	const rows = [
		{ ...summary, run: "test", kind: "test" },
		{
			...summary,
			run: "open",
			workflow: undefined,
			state: "running",
			endedAt: undefined,
			costUsd: undefined,
		},
	];
	server.use(
		http.get("*/workspaces/acme/runs", () =>
			HttpResponse.json({ page: 0, totalPages: 1, totalElements: rows.length, content: rows }),
		),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter(root);
	const table = within(
		await screen.findByRole("table", { name: "Latest runs" }, ROUTE_RENDER_WAIT),
	);
	const test = within(table.getByRole("row", { name: /^Test/u }));
	expect(test.getByRole("link", { name: "Open Run" }).getAttribute("href")).toBe(
		`${root}/${review.id}/test`,
	);

	const open = within(table.getByRole("row", { name: /^Review/u }));
	expect(open.getAllByRole("cell").map((cell) => cell.textContent)).toContain("—");
	open.getByText("Running");
	expect(open.queryByRole("link", { name: "Open Run" })).toBeNull();
});
it("says that the runs did not load, and loads them on request", async () => {
	server.use(
		http.get("*/workspaces/acme/runs", () => HttpResponse.json({ status: 500 }, { status: 500 }), {
			once: true,
		}),
		http.get("*/workspaces/acme/runs", () =>
			HttpResponse.json({ page: 0, totalPages: 1, totalElements: 1, content: [summary] }),
		),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter(root);
	await screen.findByText("We could not load runs", undefined, ROUTE_RENDER_WAIT);
	expect(screen.queryByText("No runs yet.")).toBeNull();
	await userEvent.click(screen.getByRole("button", { name: /^Retry/u }));
	await screen.findByRole("table", { name: "Latest runs" });
});
it("offers no other page before the first run", async () => {
	server.use(
		http.get("*/workspaces/acme/runs", () =>
			HttpResponse.json({ page: 0, totalPages: 0, totalElements: 0, content: [] }),
		),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter(root);
	await screen.findByText("No runs yet.", undefined, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("button", { name: "Next" })).toBeNull();
});
it("keeps the way back from a later page that is empty", async () => {
	server.use(
		http.get("*/workspaces/acme/runs", () =>
			HttpResponse.json({ page: 0, totalPages: 2, totalElements: 26, content: [] }),
		),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter(root);
	await userEvent.click(await screen.findByRole("button", { name: "Next" }, ROUTE_RENDER_WAIT));
	await screen.findByText("No runs on this page.");
	expect(screen.getByRole("button", { name: "Previous" })).toHaveProperty("disabled", false);
});
/** Opens a run at its one closed step and shows `value` as the detail that the step kept. */
async function openKeptDetail(value: string) {
	const step = {
		position: 1,
		kind: "progress",
		operation: "read",
		node: "source",
		path: ["source", "0"],
		at: end,
		state: "finished",
		attempts: [],
		ids: [],
		sourcePath: [],
		detailId: "read-one",
		attempt: 1,
	};
	server.use(
		http.get("*/workspaces/acme/practices/reviews/:id", () =>
			HttpResponse.json({ ...review, runs: [summary], outcomes: [] }),
		),
		http.post("*/workspaces/acme/calibration/workflow", () =>
			HttpResponse.json({ ...view, graph, version: "420" }),
		),
		http.get("*/workspaces/acme/runs/:run/events", () => HttpResponse.json({ content: [step] })),
		http.get("*/workspaces/acme/runs/:run/steps/read-one", () =>
			HttpResponse.json({ state: "available", value }),
		),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter(route);
	await userEvent.click(
		await screen.findByRole("rowheader", { name: /Check practices/u }, ROUTE_RENDER_WAIT),
	);
	await userEvent.click(await screen.findByRole("button", { name: "Read sources" }));
}
const readRecord = (query: object, receipt: object, pages?: object[]) =>
	JSON.stringify({
		kind: "read",
		input: query,
		output: { receipt: { query, status: "complete", ...receipt }, pages },
	});
it.each([
	[
		"a record it cannot read",
		JSON.stringify({ kind: "other" }),
		["These details are unavailable."],
	],
	["plain text", "No changed files.", ["No changed files."]],
	[
		"a read that got only a part",
		readRecord(
			{ op: "source", scope: "change" },
			{ status: "unavailable", scanned: 1, omitted: [{ source: "diff", reason: "UNKNOWN" }] },
		),
		[
			"Changed files",
			"1 file",
			"Read status · unavailable",
			"diff · The reason is unavailable.",
			"The text of this read was not kept.",
		],
	],
	[
		"a read with no passage",
		readRecord({ op: "history", path: "a.ts" }, { status: "partial" }, []),
		["Read the history of a.ts", "Read status · partial", "No passages recorded."],
	],
	[
		"a search",
		readRecord(
			{ op: "search", pattern: "Retry", scope: "tests", glob: "*.ts" },
			{ matches: 0 },
			[],
		),
		["Search for “Retry” in *.ts", "No matches."],
	],
	["a list", readRecord({ op: "list", root: "src" }, {}, []), ["List files in src"]],
	["references", readRecord({ op: "references", symbol: "retry" }, {}, []), ["Find uses of retry"]],
	[
		"an answer without a judgment",
		JSON.stringify({
			kind: "agent",
			output: "Plain answer",
			rejections: [{ attempt: 1, reason: "The quote is not in the file.", field: "evidence.0" }],
		}),
		[
			"The full record of this answer was not kept.",
			"Plain answer",
			"Rejected answers",
			"evidence.0",
		],
	],
	[
		"the turns of an answer",
		JSON.stringify({
			kind: "agent",
			turns: [
				{ instructions: "Check.", rejected: { reason: "No severity.", field: "severity" } },
				{ instructions: "Read.", read: { op: "list", root: "src" } },
				{ instructions: "Judge.", answer: "Met." },
				{ instructions: "Judge again." },
			],
		}),
		[
			"Turn 1 · Answer refused",
			"Turn 2 · List files in src",
			"Turn 3 · Answer",
			"Turn 4 · No usable reply",
		],
	],
	[
		"a quoted line from no kept passage",
		JSON.stringify({
			kind: "agent",
			prompt: "Check.",
			input: { evidence: [] },
			output: {
				kind: "check",
				judgment: {
					summary: "The retry has no limit.",
					outcome: "COULD_NOT_DETERMINE",
					problems: [
						{ quotes: [{ source: "x", revision: "r", from: 1, to: 2, quote: "while (true)" }] },
					],
				},
			},
		}),
		["The retry has no limit.", "while (true)", "Instructions"],
	],
])("shows the kept detail of a step for %s", async (_name, value, shown) => {
	await openKeptDetail(value);
	for (const text of shown) {
		await screen.findByText(text, { exact: false }, ROUTE_RENDER_WAIT);
	}
});
it("loads every page of steps and opens the stored detail from the recorded version", async () => {
	const step = {
		position: 1,
		kind: "progress",
		operation: "read",
		node: "source",
		path: ["source", "0"],
		at: end,
		state: "finished",
		attempts: [],
		ids: [],
		sourcePath: [],
		detailId: "read-one",
		attempt: 1,
	};
	server.use(
		http.get("*/workspaces/acme/practices/reviews/:id", () =>
			HttpResponse.json({ ...review, runs: [summary], outcomes: [] }),
		),
		http.post("*/workspaces/acme/calibration/workflow", () =>
			HttpResponse.json({ ...view, graph, version: "420" }),
		),
		http.get(
			"*/workspaces/acme/runs/:run/events",
			() =>
				HttpResponse.json({
					content: [{ ...step, state: "running", at: start, detailId: null }],
					nextCursor: "1",
				}),
			{ once: true },
		),
		http.get("*/workspaces/acme/runs/:run/events", ({ request }) => {
			const cursor = new URL(request.url).searchParams.get("cursor");
			return HttpResponse.json(
				[
					{
						content: [{ ...step, state: "running", position: 2, detailId: null }],
						nextCursor: "2",
					},
					{ content: [{ ...step, position: 3 }] },
				][Number(cursor) - 1],
			);
		}),
		http.get("*/workspaces/acme/runs/:run/steps/read-one", () =>
			HttpResponse.json({ state: "available", value: "Read README.md, lines 3–9." }),
		),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter(route);
	const link = await screen.findByRole("link", { name: "Default" }, ROUTE_RENDER_WAIT);
	expect(link.getAttribute("href")).toContain("version=%22420%22");
	within(screen.getByRole("table", { name: "Workflow runs" })).getByText("7");
	// The step that holds other steps is closed after its end. Its details list them.
	await userEvent.click(await screen.findByRole("rowheader", { name: /Check practices/u }));
	await userEvent.click(await screen.findByRole("button", { name: "Read sources" }));
	await screen.findByText("Read README.md, lines 3–9.", undefined, ROUTE_RENDER_WAIT);
	const stream = [...FakeEventSource.instances]
		.reverse()
		.find((source) => source.url.endsWith(`/runs/${run}/live`));
	expect(stream).toBeDefined();
	let after: string | null = null;
	server.use(
		http.get("*/workspaces/acme/runs/:run/events", ({ request }) => {
			after = new URL(request.url).searchParams.get("cursor");
			return HttpResponse.json({ status: 403 }, { status: 403 });
		}),
	);
	stream?.fail();
	await screen.findByText("The steps of one run are not available.", {}, ROUTE_RENDER_WAIT);
	screen.getByRole("region", { name: "Summary" });
	expect(after).toBe("3");
	expect(screen.queryByText("Read README.md, lines 3–9.")).toBeNull();
	await waitFor(() => expect(stream?.closed).toBe(true));
});

/** The page of a review with one comment that nobody could confirm. */
function commentPage(
	answer: () => Response,
	canDecide = true,
	entry: FeedbackPlanEntry = unconfirmed,
) {
	const sent: unknown[] = [];
	server.use(
		http.get("*/workspaces/acme/practices/reviews/:id", () =>
			HttpResponse.json({ ...review, runs: [summary], outcomes: [] }),
		),
		http.post("*/workspaces/acme/calibration/workflow", () =>
			HttpResponse.json({ ...view, graph, version: "420" }),
		),
		http.get("*/workspaces/acme/runs/:run/events", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces/acme/practices/items/:item/feedback-plan", () =>
			HttpResponse.json({ n: 1, entries: [entry], canDecide }),
		),
		http.put(
			"*/workspaces/acme/practices/items/:item/feedback-plan/sends/:key/posted",
			async ({ request, params }) => {
				sent.push({ item: params.item, key: params.key, body: await request.json() });
				return answer();
			},
		),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter(route);
	return sent;
}
const unconfirmed = {
	problemId: "77777777-7777-7777-7777-777777777777",
	state: "SAYING",
	unsure: true,
	sendKey: "send-1",
} satisfies FeedbackPlanEntry;

it("asks whether an unconfirmed comment is on the work and shows who answered", async () => {
	const sent = commentPage(() =>
		HttpResponse.json({
			n: 2,
			entries: [
				{
					problemId: unconfirmed.problemId,
					state: "PLANNED",
					unsure: false,
					decidedBy: "Lena Okafor",
					decidedAt: end,
				} satisfies FeedbackPlanEntry,
			],
			canDecide: true,
		}),
	);
	await screen.findByText("Is this comment on the work?", undefined, ROUTE_RENDER_WAIT);
	await userEvent.click(screen.getByRole("button", { name: "No" }));
	await screen.findByText(/Waiting · Lena Okafor checked the work/u);
	expect(screen.queryByText("Is this comment on the work?")).toBeNull();
	expect(sent).toStrictEqual([{ item: review.item.id, key: "send-1", body: { posted: false } }]);
});

it("keeps the question when the answer was not saved", async () => {
	commentPage(() => HttpResponse.json({ status: 500 }, { status: 500 }));
	await userEvent.click(await screen.findByRole("button", { name: "Yes" }, ROUTE_RENDER_WAIT));
	await screen.findByText("We could not save your answer. Try again.");
	screen.getByText("Is this comment on the work?");
});

it("asks an admin to confirm access before they answer for the work of somebody else", async () => {
	commentPage(() =>
		HttpResponse.json(
			{ status: 403, type: problemType("step-up-required"), maxAgeSeconds: 300 },
			{ status: 403 },
		),
	);
	await userEvent.click(await screen.findByRole("button", { name: "Yes" }, ROUTE_RENDER_WAIT));
	await screen.findByRole("dialog", { name: "Confirm access" });
	expect(screen.queryByText("We could not save your answer. Try again.")).toBeNull();
});

const removable = {
	problemId: unconfirmed.problemId,
	state: "SAID",
	unsure: false,
	commentKey: "comment-1",
	removal: "AVAILABLE",
} satisfies FeedbackPlanEntry;

async function askForRemoval() {
	await userEvent.click(
		await screen.findByRole("button", { name: "Remove comment" }, ROUTE_RENDER_WAIT),
	);
	const dialog = within(await screen.findByRole("alertdialog", { name: "Remove this comment?" }));
	await userEvent.click(dialog.getByRole("button", { name: "Remove comment" }));
}

it("asks for the removal of a comment and says that it runs", async () => {
	commentPage(() => HttpResponse.json({ status: 500 }, { status: 500 }), true, removable);
	let asked: unknown;
	server.use(
		http.put(
			"*/workspaces/acme/practices/items/:item/feedback-plan/sends/:key/removal",
			({ params }) => {
				asked = { item: params.item, key: params.key };
				return HttpResponse.json({
					n: 2,
					entries: [{ ...removable, removal: "ASKED" } satisfies FeedbackPlanEntry],
					canDecide: true,
				});
			},
		),
	);
	await askForRemoval();
	await screen.findByText("Hephaestus is removing this comment.");
	expect(asked).toStrictEqual({ item: review.item.id, key: "comment-1" });
	expect(screen.queryByRole("button", { name: "Remove comment" })).toBeNull();
	await waitFor(() =>
		expect(document.activeElement).toBe(
			screen.getByRole("heading", { name: "Comments on the work" }),
		),
	);
});

it("keeps the button and says why a comment cannot be removed now", async () => {
	commentPage(() => HttpResponse.json({ status: 500 }, { status: 500 }), true, removable);
	const detail = "Hephaestus is changing this comment. Try again in a minute.";
	server.use(
		http.put("*/workspaces/acme/practices/items/:item/feedback-plan/sends/:key/removal", () =>
			HttpResponse.json({ status: 409, detail }, { status: 409 }),
		),
	);
	await askForRemoval();
	await screen.findByText(detail);
	screen.getByRole("button", { name: "Remove comment" });
});

it("asks nothing of a reader who may not answer", async () => {
	commentPage(() => HttpResponse.json({ status: 403 }, { status: 403 }), false);
	await screen.findByText("Comment not confirmed yet", undefined, ROUTE_RENDER_WAIT);
	expect(screen.queryByText("Is this comment on the work?")).toBeNull();
	expect(screen.queryByRole("button", { name: "Yes" })).toBeNull();
	expect(screen.queryByRole("button", { name: "No" })).toBeNull();
});

it("shows nothing about the comments to a reader who may not see them", async () => {
	let asked = false;
	server.use(
		http.get("*/workspaces/acme/practices/reviews/:id", () =>
			HttpResponse.json({ ...review, runs: [summary], outcomes: [] }),
		),
		http.post("*/workspaces/acme/calibration/workflow", () =>
			HttpResponse.json({ ...view, graph, version: "420" }),
		),
		http.get("*/workspaces/acme/runs/:run/events", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces/acme/practices/items/:item/feedback-plan", () => {
			asked = true;
			return HttpResponse.json({ status: 403 }, { status: 403 });
		}),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter(route);
	await screen.findByRole("region", { name: "Summary" }, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(asked).toBe(true));
	expect(screen.queryByText("Couldn’t load the comments on the work")).toBeNull();
	expect(screen.queryByText("Comments on the work")).toBeNull();
});

it("sends the question of Run again with the request for a new review", async () => {
	let asked: unknown;
	server.use(
		http.get("*/workspaces/acme/practices/reviews/:id", () =>
			HttpResponse.json({ ...review, runs: [summary], outcomes: [] }),
		),
		http.post("*/workspaces/acme/calibration/workflow", () =>
			HttpResponse.json({ ...view, graph, version: "420" }),
		),
		http.get("*/workspaces/acme/runs/:run/events", () => HttpResponse.json({ content: [] })),
		http.post("*/workspaces/acme/practices/review-requests", async ({ request }) => {
			asked = await request.json();
			return HttpResponse.json({ status: "REFUSED", reason: "CONCURRENT_DUPLICATE" });
		}),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter(route);
	await userEvent.click(
		await screen.findByRole("button", { name: "Run again with a question" }, ROUTE_RENDER_WAIT),
	);
	const dialog = within(await screen.findByRole("dialog", { name: "Run again with a question" }));
	// Blank space around the question is not part of it.
	await userEvent.type(dialog.getByRole("textbox"), " Is the arrival date tested? ");
	await userEvent.click(dialog.getByRole("button", { name: "Run again" }));
	await waitFor(() =>
		expect(asked).toStrictEqual({
			itemId: review.item.id,
			question: "Is the arrival date tested?",
		}),
	);
	// One press of Run again asks without a question.
	await userEvent.click(screen.getByRole("button", { name: "Run again" }));
	await waitFor(() => expect(asked).toStrictEqual({ itemId: review.item.id }));
});

/** The operational page of a review with one run, of which nothing else is read. */
function operationalPage(over: object) {
	server.use(
		http.get("*/workspaces/acme/practices/reviews/:id", () =>
			HttpResponse.json({ ...review, runs: [summary], outcomes: [], ...over }),
		),
		http.post("*/workspaces/acme/calibration/workflow", () =>
			HttpResponse.json({ ...view, graph, version: "420" }),
		),
		http.get("*/workspaces/acme/runs/:run/events", () => HttpResponse.json({ content: [] })),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter(route);
}

it("keeps Cancel review for an admin whose request to cancel failed", async () => {
	operationalPage({
		live: { ...review.live, status: "RUNNING", stopping: false },
		runs: [{ ...summary, state: "running", endedAt: undefined }],
	});
	let asked = 0;
	server.use(
		http.post("*/workspaces/acme/practices/reviews/:id/cancel", () => {
			asked += 1;
			return HttpResponse.json({ status: 500 }, { status: 500 });
		}),
	);
	await userEvent.click(
		await screen.findByRole("button", { name: "Cancel review" }, ROUTE_RENDER_WAIT),
	);
	const confirm = within(await screen.findByRole("alertdialog", { name: "Cancel review?" }));
	await userEvent.click(confirm.getByRole("button", { name: "Cancel review" }));
	await screen.findByText("Couldn’t cancel the review.");
	screen.getByRole("button", { name: "Cancel review" });
	expect(asked).toBe(1);
});

const view = {
	workflow: "default",
	state: "ready",
	active: "420",
	draft: "429",
	draftRevision: 1,
	version: "429",
	files: { "workflow.ts": closed.source },
	practices: { explanation: "72" },
	versions: [
		{ id: "420", version: 7, runnable: true, createdAt: start },
		{ id: "429", version: 8, runnable: true, createdAt: end },
	],
	setting: { workflow: "default", mode: "manual", revision: 0, requireRepair: false, cases: [] },
	history: [],
	graph: closed,
};

const caseId = "e0ff2acf-1355-4333-a1f6-d203ea1ecdd7";
const expectation = {
	practice: "explanation",
	decidedAtVersion: "72",
	decidedAtVersionNumber: 3,
	expected: "MET",
	why: "The closing comment gives the reason.",
	revision: 2,
	changedByYou: true,
	changedAt: start,
};
const testSide = { review: review.id, run, state: "COMPLETED", limits: [], startedAt: start };
function testHandlers() {
	return [
		http.post("*/workspaces/acme/calibration/workflow", () => HttpResponse.json(view)),
		http.get("*/workspaces/acme/calibration/test-cases", () =>
			HttpResponse.json({
				content: [
					{
						id: caseId,
						itemId: "5",
						reference: review.item.reference,
						itemVersion: "version",
						capturedAt: start,
						expiresAt: end,
						limitations: [],
						expectations: [expectation],
					},
				],
			}),
		),
		http.get("*/workspaces/acme/calibration/tests", ({ request }) => {
			const query = new URL(request.url).searchParams;
			expect(query.get("compareWith")).toBe("420");
			expect([query.get("workflow"), query.get("version"), query.getAll("cases")]).toStrictEqual([
				"default",
				"429",
				[caseId],
			]);
			return HttpResponse.json({
				workflow: "default",
				version: "429",
				compareWith: "420",
				refused: [],
				rows: [
					{
						caseId,
						practice: "explanation",
						practiceVersion: "72",
						expectation,
						comparison: { ...testSide, outcome: "NOT_MET", summary: "Previous answer" },
						tested: { ...testSide, outcome: "MET", summary: "New answer" },
						reading: "NOW_RIGHT",
					},
				],
			});
		}),
		...reviewHandlers(),
	];
}

it("shows the tests of the version beside the version in use and runs them for the listed cases", async () => {
	const requests: unknown[] = [];
	const plans: unknown[] = [];
	server.use(
		...testHandlers(),
		http.post("*/workspaces/acme/calibration/tests/plan", async ({ request }) => {
			plans.push(await request.json());
			return HttpResponse.json({ tests: 2, costUsd: 0.14, refused: [] });
		}),
		http.post("*/workspaces/acme/calibration/tests", async ({ request }) => {
			requests.push(await request.json());
			return HttpResponse.json({
				workflow: "default",
				version: "429",
				rows: [],
				refused: [],
				itemTests: [],
			});
		}),
	);
	renderRouteAtWithRouter("/w/acme/admin/workflows/default");
	await userEvent.click(await screen.findByRole("tab", { name: "Tests" }, ROUTE_RENDER_WAIT));
	await screen.findAllByText("Now right");
	const table = within(screen.getByRole("table", { name: "Test cases" }));
	await userEvent.click(table.getByRole("link"));
	await screen.findByText("Previous answer");
	screen.getByText("New answer");
	screen.getByText("Only you can read the answer and this reason.");
	await userEvent.keyboard("{Escape}");
	await userEvent.click(await screen.findByRole("button", { name: "Run tests" }));
	await screen.findByText(/Estimated cost: \$0\.14/u);
	expect(requests).toHaveLength(0);
	await userEvent.click(screen.getByRole("button", { name: "Start tests" }));
	await waitFor(() => expect(requests).toHaveLength(1));
	expect(requests).toStrictEqual(plans);
	expect(requests).toMatchObject([
		{ workflow: "default", version: "429", compareWith: "420", cases: [caseId] },
	]);
});

it("estimates a live test without saving the item or starting before confirmation", async () => {
	const requests: unknown[] = [];
	const url = "https://github.com/acme/app/pull/42";
	server.use(
		...testHandlers(),
		http.post("*/workspaces/acme/calibration/tests/plan", async ({ request }) => {
			requests.push(await request.json());
			return HttpResponse.json({ tests: 2, refused: [] });
		}),
		http.post("*/workspaces/acme/calibration/tests", async ({ request }) => {
			requests.push(await request.json());
			return HttpResponse.json({
				workflow: "default",
				version: "429",
				rows: [],
				refused: [],
				itemTests: [{ version: "429", review: review.id }],
			});
		}),
	);
	renderRouteAtWithRouter("/w/acme/admin/workflows/default");
	await userEvent.click(await screen.findByRole("tab", { name: "Tests" }, ROUTE_RENDER_WAIT));
	await userEvent.click(await screen.findByRole("button", { name: "Test one item" }));
	const dialog = within(await screen.findByRole("dialog"));
	await userEvent.type(dialog.getByRole("textbox"), url);
	await userEvent.click(dialog.getByRole("button", { name: "Estimate cost" }));
	await screen.findByText(/Estimated cost: unknown/u);
	expect(requests).toMatchObject([
		{
			workflow: "default",
			version: "429",
			compareWith: "420",
			cases: [],
			item: { practiceSlug: "explanation", itemUrl: url },
		},
	]);
	await userEvent.click(screen.getByRole("button", { name: "Start tests" }));
	await screen.findByRole("link", { name: "Open test" });
	expect(requests[1]).toStrictEqual(requests[0]);
});

it("keeps the draft beside an answer that was saved elsewhere and saves over it with its revision", async () => {
	const requests: { revision: number; why: string }[] = [];
	const theirs = { ...expectation, expected: "NOT_MET", why: "Theirs.", revision: 3 };
	server.use(
		...testHandlers(),
		http.put(
			"*/workspaces/acme/calibration/test-cases/:caseId/expectation",
			async ({ request }) => {
				const body = z
					.object({ revision: z.number(), why: z.string() })
					.parse(await request.json());
				requests.push(body);
				const saved = { ...theirs, expected: "MET", why: body.why, revision: 4 };
				const answers = [
					{ state: "conflict", expectation: theirs },
					{ state: "saved", expectation: saved },
				];
				return HttpResponse.json(answers[requests.length - 1]);
			},
		),
	);
	renderRouteAtWithRouter(`/w/acme/admin/workflows/default?detail=test:${caseId}~72`);
	const reason = await screen.findByRole("textbox", { name: "Reason" }, ROUTE_RENDER_WAIT);
	await userEvent.type(reason, " Mine.");
	await userEvent.click(screen.getByRole("button", { name: "Save expected answer" }));
	await screen.findByText(/Theirs\./u);
	expect(screen.getByRole<HTMLTextAreaElement>("textbox", { name: "Reason" }).value).toBe(
		"The closing comment gives the reason. Mine.",
	);
	await userEvent.click(screen.getByRole("button", { name: "Save expected answer" }));
	await waitFor(() => expect(requests).toHaveLength(2));
	expect(requests.map((request) => request.revision)).toStrictEqual([2, 3]);
});

const topicId = "54680d5f-2100-4a05-add1-77df229240ba";
const replyId = "f9658a15-ac68-4fdb-b238-2a8565bc4f17";
const room = { id: "ec480f4b-44fe-43b7-af14-e764be71976e", kind: "app", archived: false };
function searchPage(cursor: string | null) {
	const more = cursor === "second";
	return HttpResponse.json({
		nextCursor: more ? undefined : "second",
		content: [
			{
				at: start,
				conversation: room,
				nativeId: more ? "reply" : "topic",
				revision: "1",
				roomId: room.id,
				entryId: more ? replyId : topicId,
				parentEntryId: more ? topicId : undefined,
			},
		],
	});
}
function personalHandlers() {
	return [
		http.get("*/workspaces/acme/conversation", () =>
			HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
		),
		http.get("*/workspaces/acme/notes", () => HttpResponse.json([])),
	];
}
it("searches across conversation pages to the matching thread", async () => {
	const searchRequests: (string | null)[] = [];
	server.use(
		...personalHandlers(),
		http.get("*/workspaces/acme/activity", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces/acme/conversations", () => HttpResponse.json([room])),
		http.get("*/workspaces/acme/conversations/search", ({ request }) => {
			const params = new URL(request.url).searchParams;
			searchRequests.push(params.get("query"));
			return searchPage(params.get("cursor"));
		}),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter("/w/acme/activity");
	await userEvent.click(
		await screen.findByRole("tab", { name: "Conversations" }, ROUTE_RENDER_WAIT),
	);
	await userEvent.type(
		await screen.findByRole("searchbox", { name: "Search your messages" }),
		"planning{Enter}",
	);
	await screen.findByText("1 message so far with “planning”. Open one to read it.");
	await userEvent.click(screen.getByRole("button", { name: "Show more messages" }));
	await screen.findByText("2 messages with “planning”. Open one to read it.");
	expect(screen.queryByRole("button", { name: "Show more messages" })).toBeNull();
	expect(searchRequests).toStrictEqual(["planning", "planning"]);
	const answer = screen
		.getAllByRole("link")
		.find((element) => element.getAttribute("href")?.includes(`entry=${replyId}`) === true);
	expect(answer?.getAttribute("href")).toContain(`conversation=${room.id}`);
	expect(answer?.getAttribute("href")).toContain(`thread=${topicId}`);
});

it.each([
	{ audience: "BOARD", kind: "review" },
	{ audience: "PERSONAL", kind: "review" },
	{ audience: "OPERATIONAL", kind: "personal" },
])(
	"does not fetch private steps on a direct admin link for $audience $kind",
	async ({ audience, kind }) => {
		const reads: string[] = [];
		server.use(
			http.get("*/workspaces/acme/practices/reviews/:id", () =>
				HttpResponse.json({ ...review, audience, runs: [{ ...summary, kind }], outcomes: [] }),
			),
			http.post("*/workspaces/acme/calibration/workflow", () => {
				reads.push("source");
				return HttpResponse.json({ ...view, graph });
			}),
			http.get("*/workspaces/acme/runs/:run/events", () => {
				reads.push("steps");
				return HttpResponse.json({ content: [] });
			}),
			...reviewHandlers(),
		);
		renderRouteAtWithRouter(route);
		await screen.findByText("This run is unavailable.", {}, ROUTE_RENDER_WAIT);
		expect(reads).toStrictEqual([]);
	},
);

it("keeps Guidance in the same conversation through a stop and resume", async () => {
	const conversationId = "a4af694e-a2c2-48f6-bc13-2e12d1337717";
	const commands: unknown[] = [];
	const respond = (state: string, text: string) =>
		HttpResponse.json({ conversationId, state, messages: [{ position: 1, text }] });
	server.use(
		http.post("*/workspaces/acme/calibration/workflow", async ({ request }) => {
			const body: unknown = await request.json();
			return HttpResponse.json({
				...view,
				version: z.object({ version: z.string().default(view.version) }).parse(body).version,
			});
		}),
		http.post("*/workspaces/acme/calibration/open", () =>
			respond("active", "Which test should I check?"),
		),
		http.post("*/workspaces/acme/calibration/steer", async ({ request }) => {
			commands.push(await request.json());
			return respond("active", "Checking the saved case.");
		}),
		http.post("*/workspaces/acme/calibration/stop", async ({ request }) => {
			commands.push(await request.json());
			return respond("stopped", "Stopped.");
		}),
		http.post("*/workspaces/acme/calibration/resume", async ({ request }) => {
			commands.push(await request.json());
			return respond("active", "Resumed.");
		}),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter("/w/acme/admin/workflows/default");
	await userEvent.click(await screen.findByRole("button", { name: "Guidance" }, ROUTE_RENDER_WAIT));
	await userEvent.click(screen.getByRole("button", { name: "Start conversation" }));
	await screen.findByText("Which test should I check?");
	const text = "Check the saved case.";
	await userEvent.type(screen.getByRole("textbox", { name: "Message" }), text);
	await userEvent.click(screen.getByRole("button", { name: "Send" }));
	await screen.findByText("Checking the saved case.");
	await userEvent.click(screen.getByRole("tab", { name: "Versions" }));
	await userEvent.click(screen.getByRole("button", { name: "Version 7 · In use" }));
	await waitFor(() =>
		expect(
			screen.getByRole("button", { name: "Version 7 · In use" }).hasAttribute("disabled"),
		).toBe(true),
	);
	screen.getByText("Checking the saved case.");
	await userEvent.click(screen.getByRole("button", { name: "Stop" }));
	await userEvent.click(await screen.findByRole("button", { name: "Resume" }));
	await screen.findByText("Resumed.");
	expect(commands).toMatchObject([
		{ conversationId, text },
		{ conversationId },
		{ conversationId },
	]);
});

const refused = () => HttpResponse.json({ status: 500 }, { status: 500 });
const denied = () => HttpResponse.json({ status: 403 }, { status: 403 });

it("reads personal steps from the member route without an admin request", async () => {
	/** Whether each read of the run offered to stop it. */
	const offers: boolean[] = [];
	let progress = { status: "RUNNING", stopping: false };
	let stopped = false;
	const trace = () => ({
		review,
		item: review.item,
		live: {
			...review.live,
			...progress,
			workflows: [{ key: "default", name: "Test workflow", state: "OPEN" }],
		},
		events: [],
		checks: [],
		runs: [summary],
		outcomes: [
			{
				run,
				target: "mine",
				practiceName: "Add a regression test",
				practiceVersionId: 1,
				practiceId: 1,
				state: "unchecked",
				reason: "INVALID_ANSWER",
			},
		],
	});

	const cursors: (string | null)[] = [];
	const repeated = "b9de9d01-715d-4c5a-acdd-6cffb15268f0";
	server.use(
		// The first cancel and the first repeat are refused, and the reader presses again.
		http.post(`${personalRun}/stop`, refused, { once: true }),
		http.post(`${personalRun}/again`, refused, { once: true }),
		http.post(`${personalRun}/stop`, () => {
			stopped = true;
			progress = { status: "RUNNING", stopping: true };
			return new HttpResponse(null, { status: 204 });
		}),
		http.post(`${personalRun}/again`, () => HttpResponse.json({ reviewId: repeated })),
		http.get(`${personalRun}/page`, () => {
			offers.push(!stopped);
			return HttpResponse.json({
				canStop: !stopped,
				availability: "available",
				graph: {
					name: "Test workflow",
					sequence: [{ id: "change", label: "Read changes", kind: "read", body: [] }],
				},
			});
		}),

		...personalHandlers(),
		http.get(`*/workspaces/acme/evaluation/traces/mine/${review.id}`, () =>
			HttpResponse.json(trace()),
		),
		http.get("*/workspaces/acme/my-reviews", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces/acme/evaluation/traces/items/:item/mine", () =>
			HttpResponse.json(trace()),
		),
		http.get(`${personalRun}/events`, ({ request }) => {
			const cursor = new URL(request.url).searchParams.get("cursor");
			cursors.push(cursor);

			const startPage = (position: number) => ({
				content: [
					{
						position,
						kind: "progress",
						path: ["change", "1"],
						node: "change",
						operation: "read",
						at: start,
						state: "running",
						attempts: [],
						sourcePath: [],
						ids: [],
					},
				],
				nextCursor: String(position),
			});
			const resultPage = {
				content: [
					{
						position: 3,
						kind: "progress",
						path: ["change", "1"],
						node: "change",
						operation: "read",
						at: start,
						state: "finished",
						attempts: [],
						sourcePath: [],
						ids: [],
						detailId: "private",
					},
					{
						position: 4,
						kind: "end",
						state: "finished",
						path: [],
						attempts: [],
						ids: [],
						sourcePath: [],
					},
				],
			};
			return HttpResponse.json(
				[startPage(1), startPage(2), resultPage, undefined, { content: [] }][Number(cursor)],
			);
		}),
		http.get(`${personalRun}/steps/private`, () =>
			HttpResponse.json({ state: "available", value: "Read the personal record." }),
		),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter(`/w/acme/my-reviews?review=${review.id}/${review.item.id}`);
	const link = await screen.findByRole(
		"link",
		{ name: "See how the review ran" },
		ROUTE_RENDER_WAIT,
	);
	expect(link.getAttribute("href")).toBe(memberRun);
	await userEvent.click(link);
	await screen.findByRole(
		"button",
		{ name: "Add a regression test · Test workflow · Not reviewed" },
		ROUTE_RENDER_WAIT,
	);
	await waitFor(() => expect(cursors).toStrictEqual([null, "1", "2"]));
	await userEvent.click(
		await screen.findByRole("rowheader", { name: /Read changes/u }, ROUTE_RENDER_WAIT),
	);
	await screen.findByText("Read the personal record.", {}, ROUTE_RENDER_WAIT);
	const live = FakeEventSource.instances.find((source) => source.url.endsWith(`/runs/${run}/live`));
	expect(live).toBeDefined();
	live?.emit("changed", "refresh");
	await waitFor(() => expect(cursors).toStrictEqual([null, "1", "2", "4"]));
	await userEvent.click(screen.getByRole("button", { name: "Close details" }));
	expect(screen.queryByText("Read the personal record.")).toBeNull();
	// The workflow of the review opens its run, which ended and can run again.
	await userEvent.click(screen.getByRole("button", { name: "Test workflow" }));
	await userEvent.click(await screen.findByRole("button", { name: "Run this workflow again" }));
	await screen.findByText("Couldn’t run this workflow again.");
	await userEvent.click(screen.getByRole("button", { name: "Run this workflow again" }));
	const next = await screen.findByRole("link", { name: "Open new review" });
	expect(next.getAttribute("href")).toBe(`/w/acme/reviews/${repeated}`);
	await userEvent.click(screen.getByRole("button", { name: "Cancel review" }));
	const confirm = within(await screen.findByRole("alertdialog", { name: "Cancel review?" }));
	await userEvent.click(confirm.getByRole("button", { name: "Cancel review" }));
	await screen.findByText("Couldn’t cancel the review.");
	await userEvent.click(screen.getByRole("button", { name: "Cancel review" }));
	await userEvent.click(
		within(await screen.findByRole("alertdialog", { name: "Cancel review?" })).getByRole("button", {
			name: "Cancel review",
		}),
	);
	await waitFor(() => expect(stopped).toBe(true));
	// The button keeps the focus after the run no longer offers to stop, and Run again takes it at the end.
	live?.emit("changed", "refresh");
	await waitFor(() => expect(offers).toContain(false));
	await waitFor(() =>
		expect(document.activeElement).toBe(screen.getByRole("button", { name: "Canceling…" })),
	);
	progress = { status: "CANCELED", stopping: false };
	live?.emit("changed", "refresh");
	await waitFor(() =>
		expect(document.activeElement).toBe(screen.getByRole("button", { name: "Run again" })),
	);
	// An open step leaves the page when the reader loses access to the run.
	await userEvent.click(screen.getByRole("rowheader", { name: /Read changes/u }));
	await screen.findByText("Read the personal record.", {}, ROUTE_RENDER_WAIT);
	server.use(http.get(`${personalRun}/page`, denied), http.get(`${personalRun}/events`, denied));
	live?.emit("changed", "refresh");
	await waitFor(() => expect(screen.queryByText("Read the personal record.")).toBeNull());
});

it("turns automatic adoption off and offers no conditions to choose", async () => {
	const setting = {
		...view.setting,
		mode: "automatic",
		revision: 4,
		maxCostUsd: 5,
		cases: [{ id: caseId, expectationVersion: "2026-03-21T08:20:00.123456Z" }],
	};
	const changes: unknown[] = [];
	server.use(
		http.post("*/workspaces/acme/calibration/workflow", () =>
			HttpResponse.json({ ...view, setting }),
		),
		http.get("*/workspaces/acme/calibration/test-cases", () => HttpResponse.json({ content: [] })),
		http.post("*/workspaces/acme/calibration/setting", async ({ request }) => {
			changes.push(await request.json());
			return HttpResponse.json({ ...view, state: "saved" });
		}),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter("/w/acme/admin/workflows/default");
	await userEvent.click(await screen.findByRole("tab", { name: "Tests" }, ROUTE_RENDER_WAIT));
	await screen.findByText("Automatic adoption is on");
	expect(screen.queryByRole("button", { name: "Save automatic adoption" })).toBeNull();
	await userEvent.click(screen.getByRole("button", { name: "Turn off automatic adoption" }));
	await waitFor(() =>
		expect(changes).toStrictEqual([
			{ workflow: "default", revision: 4, mode: "manual", cases: [], requireRepair: false },
		]),
	);
});
it.for([
	{
		failure: "conflict",
		response: () => HttpResponse.json({ ...view, state: "conflict" }),
		expected: /We could not save the draft/u,
	},
	{
		failure: "compile",
		response: () =>
			HttpResponse.json(
				{ detail: 'workflow.ts:2: Unknown name "titel". Choose from title.' },
				{ status: 400 },
			),
		expected: 'Line 2 · Unknown name "titel". Choose from title.',
	},
])(
	"keeps the edit after a $failure error and retries with the recorded draft revision",
	async ({ response, expected }, { onTestFinished }) => {
		const range = vi.spyOn(document, "createRange").mockImplementation(() => {
			// jsdom does not measure text. CodeMirror needs a fresh range for each selection.
			const selection = new Range();
			return Object.assign(selection, {
				getClientRects: () => [],
				getBoundingClientRect: () => new DOMRect(),
			});
		});
		onTestFinished(() => range.mockRestore());
		const writes: unknown[] = [];
		server.use(
			http.post("*/workspaces/acme/calibration/workflow", () => HttpResponse.json(view)),
			http.post(
				"*/workspaces/acme/calibration/edit",
				async ({ request }) => {
					writes.push(await request.json());
					return response();
				},
				{ once: true },
			),
			http.post("*/workspaces/acme/calibration/edit", async ({ request }) => {
				writes.push(await request.json());
				return HttpResponse.json({ ...view, state: "saved" });
			}),
			...reviewHandlers(),
		);
		renderRouteAtWithRouter("/w/acme/admin/workflows/default");
		const user = userEvent.setup();
		await user.click(await screen.findByRole("button", { name: "Edit" }, ROUTE_RENDER_WAIT));
		const source = await screen.findByLabelText("Workflow source");
		source.focus();
		await user.paste("// Test edit\n");
		await screen.findByText("Save the change to see its steps.");
		await user.click(screen.getByRole("button", { name: "Save" }));
		await screen.findByText(expected);
		await user.click(screen.getByRole("button", { name: "Save" }));
		await waitFor(() => expect(writes).toHaveLength(2));
		expect(writes[0]).toMatchObject({
			workflow: "default",
			op: "write",
			draftRevision: 1,
			expectedVersion: "429",
			practices: view.practices,
			files: { "workflow.ts": `// Test edit\n${closed.source}` },
		});
		expect(writes[1]).toStrictEqual(writes[0]);
	},
);

it("keeps a sibling result when the model returned an invalid answer and lists all calls", async () => {
	const ids = ["failure", "check"];
	const path = ["targets", "1"];
	const base = { kind: "progress", sourcePath: [], at: start, attempts: [], ids: [] };
	const calls = ["failed", "usable"].map((state, index) => ({
		id: String(index),
		call: "judge",
		attempt: index + 1,
		startedAt: start,
		endedAt: end,
		end: state,
		model: "Example model",
		costUsd: 0.03,
		inputTokens: 24,
		outputTokens: 20,
	}));
	server.use(
		http.get("*/workspaces/acme/practices/reviews/:id", () =>
			HttpResponse.json({
				...review,
				practices: [
					{ practiceVersionId: "12", practiceName: "Include tests" },
					{ practiceVersionId: "13", practiceName: "Check access" },
				],
				runs: [{ ...summary, position: 4 }],
				outcomes: [
					{
						target: "failure",
						run,
						practiceId: 1,
						practiceVersionId: 12,
						state: "unchecked",
						reason: "INVALID_ANSWER",
					},
					{
						target: "check",
						run,
						practiceId: 2,
						practiceVersionId: 13,
						state: "check",
						verdict: "MET",
					},
				],
			}),
		),
		http.post("*/workspaces/acme/calibration/workflow", () =>
			HttpResponse.json({ ...view, graph }),
		),
		http.get("*/workspaces/acme/runs/:run/events", () =>
			HttpResponse.json({
				content: [
					{ ...base, position: 1, kind: "expected", path, ids },
					{
						...base,
						position: 2,
						node: "judge",
						state: "running",
						path: [...path, "failure", "judge", "1"],
					},
					{
						...base,
						position: 3,
						node: "judge",
						state: "failed",
						reason: "INVALID_ANSWER",
						at: end,
						path: [...path, "failure", "judge", "1"],
						attempts: calls,
					},
					{ ...base, position: 4, kind: "end", state: "finished", path: [] },
				],
			}),
		),
		http.get("*/workspaces/acme/runs/:run/evidence/failure", () =>
			HttpResponse.json({ state: "unavailable" }),
		),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter(route);
	const checks = within(
		await screen.findByRole("table", { name: "Review checks" }, ROUTE_RENDER_WAIT),
	);
	checks.getByRole("button", { name: "Check access · Default · Met" });
	await checks.findByText("Check the practice · The answer did not meet the requirements.");
	await userEvent.click(
		checks.getByRole("button", { name: "Include tests · Default · Not reviewed" }),
	);
	await screen.findByText(/Example model · Failed/u);
	screen.getByText(/Example model · Response received/u);
});

/** A stored record as the server returns it: the value is text. */
const stored = (value: unknown) =>
	HttpResponse.json({ state: "available", value: JSON.stringify(value) });

it("opens a result with its problems, the reads of its check, its feedback and the stored answer", async () => {
	// The fixture's result of this review that is not met. It has three problems and feedback in two places.
	const checkId = "66666666-6666-6666-6666-666666666666";
	const service =
		"server/application/src/main/java/de/tum/cit/aet/hephaestus/learning/reviewoutput/ReviewQueryService.java";
	const target = "errors";
	const inside = ["targets", "1", target];
	const base = { kind: "progress", sourcePath: [], attempts: [], ids: [] };
	const call = {
		id: "1",
		call: "judge",
		attempt: 1,
		startedAt: start,
		endedAt: end,
		end: "usable",
		model: "Example model",
		costUsd: 0.03,
		inputTokens: 24,
		outputTokens: 20,
	};
	const gap = { source: "docs/large.md", reason: "RESOURCE_LIMIT" };
	const search = { op: "search", scope: "repository", pattern: "NotFoundException" };
	const changes = { op: "source", scope: "change" };
	const file = "server/ReviewQueryService.java";
	const passage = { source: "change", revision: "4f2a", from: 110, to: 125, path: file, text: "a" };
	const controller = { ...passage, from: 7, to: 7, path: "server/ReviewQueryController.java" };
	const answer = {
		kind: "agent",
		input: {
			evidence: [
				{ query: changes, status: "complete", pages: [passage, controller] },
				{ query: search, status: "partial", omitted: [gap], pages: [] },
			],
		},
		turns: [
			{ instructions: "Search before you answer.", read: search },
			{
				instructions: "Answer as JSON.",
				answer: "{}",
				rejected: { field: "summary", reason: "The summary is missing." },
			},
			{ instructions: "Answer again.", answer: '{"outcome":"NOT_MET"}' },
		],
		output: {
			kind: "check",
			judgment: {
				summary: "Two failures share one status code.",
				outcome: "NOT_MET",
				problems: [
					{
						quotes: [
							{ source: "change", revision: "4f2a", from: 116, to: 119, quote: "orElseThrow" },
							{ source: "wiki", revision: "1", from: 4, to: 4, quote: "Answer 403" },
						],
					},
				],
			},
		},
	};
	const read = {
		kind: "read",
		input: changes,
		output: {
			receipt: {
				query: changes,
				status: "partial",
				cursor: "45",
				scanned: 2,
				total: 5,
				omitted: [gap],
			},
			pages: [{ ...passage, from: 7, to: 7 }],
		},
	};
	const coverage = [
		{
			receipts: [
				{ id: "1", query: search, status: "complete", matches: 1 },
				{
					id: "2",
					query: { op: "range", path: "README.md", from: 3, to: 9 },
					status: "partial",
					matches: 0,
				},
			],
			read: [{ source: file, revision: "4f2a", from: 110, to: 125 }],
		},
	];
	server.use(
		http.get("*/workspaces/acme/practices/reviews/:id", () =>
			HttpResponse.json({
				...review,
				practices: [{ practiceVersionId: "13", practiceName: "Errors carry their context" }],
				runs: [{ ...summary, position: 6 }],
				outcomes: [
					{
						target,
						run,
						practiceId: 3,
						practiceVersionId: 13,
						state: "check",
						verdict: "NOT_MET",
						checkId,
					},
				],
			}),
		),
		http.post("*/workspaces/acme/calibration/workflow", () =>
			HttpResponse.json({ ...view, graph, version: "420" }),
		),
		http.get("*/workspaces/acme/runs/:run/events", () =>
			HttpResponse.json({
				content: [
					{ ...base, position: 1, kind: "expected", path: ["targets", "1"], ids: [target] },
					{
						...base,
						position: 2,
						node: "source",
						operation: "read",
						state: "running",
						at: start,
						path: [...inside, "source", "1"],
					},
					{
						...base,
						position: 3,
						node: "source",
						operation: "read",
						state: "finished",
						at: end,
						path: [...inside, "source", "1"],
						detailId: "read",
					},
					{
						...base,
						position: 4,
						node: "judge",
						operation: "agent",
						state: "running",
						at: end,
						path: [...inside, "judge", "1"],
					},
					{
						...base,
						position: 5,
						node: "judge",
						operation: "agent",
						state: "finished",
						at: end,
						path: [...inside, "judge", "1"],
						detailId: "answer",
						attempts: [call],
					},
					{ ...base, position: 6, kind: "end", state: "finished", path: [], at: end },
				],
			}),
		),
		http.get(`*/workspaces/acme/runs/:run/evidence/${target}`, () => stored({ coverage })),
		http.get("*/workspaces/acme/runs/:run/steps/answer", () => stored(answer)),
		http.get("*/workspaces/acme/runs/:run/steps/read", () => stored(read)),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter(route);
	const checks = within(
		await screen.findByRole("table", { name: "Review checks" }, ROUTE_RENDER_WAIT),
	);
	// The row of the practice names each problem of the recorded result, with its place in the work.
	await checks.findByText(
		"A missing row and a missing grant both become a 404",
		undefined,
		ROUTE_RENDER_WAIT,
	);
	checks.getByText(`${service}:116–119`);
	await userEvent.click(
		checks.getByRole("button", { name: "Errors carry their context · Default · Not met" }),
	);
	const details = within(await screen.findByRole("region", { name: "Details" }));
	details.getByText("A cache miss and a permission failure come back as the same 404");
	details.getByText("A missing row and a missing grant both become a 404");
	details.getByText(
		"Fetch the row first, then check the grant, and answer 403 when the caller may not read it.",
	);

	// What the check read of the work, and each read and search that it asked for. A count of one is singular.
	await details.findByText("Read changes · 1 passage", undefined, ROUTE_RENDER_WAIT);
	details.getByText("Lines 110–125 · 4f2a");
	details.getByText("Search for “NotFoundException” in repository · 1 match");
	details.getByText("Read README.md · Lines 3–9 · partial");

	// Where the feedback of this result went.
	const page = await details.findByRole("link", { name: "On the practice page" });
	expect(page.getAttribute("href")).toContain("/w/acme/admin/practices/reviews/feedback");
	expect(page.getAttribute("href")).toContain("bbbbbbbb-3333-3333-3333-333333333333");

	// The stored answer opens first, because the check has a result.
	await details.findByText("Two failures share one status code.", undefined, ROUTE_RENDER_WAIT);
	details.getByText(`${file} · Diff · Lines 116–119`);
	details.getByText("Source not in this record · Line 4");
	details.getByRole("heading", { name: "Changed files" });
	details.getByText(`${file} · Lines 110–125`);
	details.getByText("1 file read · ReviewQueryController.java");
	details.getByText("Read status · partial");
	details.getByText("docs/large.md · The workflow reached a resource limit.");
	details.getByText("No passages recorded.");
	details.getByText("Turn 1 · Search for “NotFoundException” in repository");
	details.getByText("Turn 3 · Answer");
	details.getByText(/Example model · Response received · \$0\.03 · 44 tokens/u);
	await userEvent.click(details.getByText("Turn 2 · Answer refused"));
	await details.findByText("Answer as JSON.");
	details.getByText("The summary is missing.");
	const judge = details.getByRole("link", { name: "Open workflow · Check the practice" });
	expect(judge.getAttribute("href")).toContain("line=42");

	// A step of the check opens its own record: the receipt of the read and the text that it kept.
	await userEvent.click(details.getByRole("button", { name: "Read sources" }));
	await screen.findByText("Step · Default");
	const step = within(screen.getByRole("region", { name: "Details" }));
	await step.findByText("2 of 5 files", undefined, ROUTE_RENDER_WAIT);
	step.getByRole("heading", { name: "Changed files" });
	step.getByText("More remained after this read.");
	step.getByText("docs/large.md · The workflow reached a resource limit.");
	step.getByText(`${file} · Line 7`);
	const source = step.getByRole("link", { name: "Open workflow · Read sources" });
	expect(source.getAttribute("href")).toContain("line=20");
	expect(step.queryByText("Two failures share one status code.")).toBeNull();
});

it("loads the later activity of Hephaestus on request", async () => {
	const cursors: (string | null)[] = [];
	const row = { position: 1, at: start, source: "person", kind: "said", conversation: room.id };
	const pages = new Map([
		[null, { content: [row], nextCursor: "1" }],
		["1", { content: [{ ...row, position: 2, kind: "quiet", reason: "quiet" }] }],
	]);
	server.use(
		...personalHandlers(),
		http.get("*/workspaces/acme/activity", ({ request }) => {
			const cursor = new URL(request.url).searchParams.get("cursor");
			cursors.push(cursor);
			return HttpResponse.json(pages.get(cursor));
		}),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter("/w/acme/activity");
	await screen.findByText("Message", undefined, ROUTE_RENDER_WAIT);
	expect(screen.queryByText("Hephaestus sent no message")).toBeNull();
	await userEvent.click(await screen.findByRole("button", { name: "Show later activity" }));
	await screen.findByText("Hephaestus sent no message");
	expect(cursors.slice(0, 2)).toStrictEqual([null, "1"]);
});

const recordedStep = {
	position: 1,
	kind: "progress",
	node: "judge",
	operation: "agent",
	path: ["judge", "1"],
	state: "finished",
	at: end,
	ids: [],
	sourcePath: [],
	attempts: [],
};
function openPersonalRun(page: () => Response, content: RunEvent[]) {
	server.use(
		...personalHandlers(),
		http.get(`*/workspaces/acme/evaluation/traces/mine/${review.id}`, () =>
			HttpResponse.json({
				review,
				item: review.item,
				live: { ...review.live, status: "COMPLETE" },
				events: [],
				checks: [],
				runs: [summary, { ...summary, run: "other", workflow: "Another workflow" }],
				outcomes: [],
			}),
		),
		http.get(`${personalRun}/page`, page),
		http.get(`${personalRun}/events`, () => HttpResponse.json({ content })),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter(memberRun);
}
const availablePage = () =>
	HttpResponse.json({
		availability: "available",
		canStop: false,
		graph: {
			name: "Personal workflow",
			sequence: [{ id: "judge", kind: "agent", label: "Check the change", body: [] }],
		},
	});
it("retries a temporary history failure without calling the unread step skipped", async () => {
	openPersonalRun(refused, [recordedStep]);
	await screen.findByText("Couldn’t load the workflow runs", {}, ROUTE_RENDER_WAIT);
	expect(screen.queryByText("Skipped")).toBeNull();
	server.use(http.get(`${personalRun}/page`, availablePage));
	await userEvent.click(screen.getByRole("button", { name: "Retry" }));
	await waitFor(
		() =>
			expect(
				FakeEventSource.instances.some((source) => source.url.endsWith(`/runs/${run}/live`)),
			).toBe(true),
		ROUTE_RENDER_WAIT,
	);
	await userEvent.click(
		await screen.findByRole("rowheader", { name: /Check the change/u }, ROUTE_RENDER_WAIT),
	);
	await screen.findByText("The full record of an answer was not kept.", {}, ROUTE_RENDER_WAIT);
	expect(screen.queryByText("Another workflow")).toBeNull();
	expect(screen.queryByText("Cost")).toBeNull();
	expect(screen.queryByRole("link", { name: /Open workflow/u })).toBeNull();
});

it("opens the rejected answer before a later note and explains which linked work was unread", async () => {
	server.use(
		http.get(`${personalRun}/steps/bad`, () =>
			HttpResponse.json({
				state: "available",
				failure: { reason: "INVALID_ANSWER", field: "problems", answer: "An incomplete reply" },
				unread: [{ reference: "issue 42", reason: "NO_ACCESS" }],
			}),
		),
		http.get(`${personalRun}/steps/note`, () => HttpResponse.json({ state: "expired" })),
	);
	openPersonalRun(availablePage, [
		{ ...recordedStep, state: "failed", detailId: "bad", reason: "INVALID_ANSWER" },
		{ ...recordedStep, position: 2, operation: "log", detailId: "note", path: ["judge", "2"] },
	]);
	await userEvent.click(
		within(await screen.findByLabelText("Steps", {}, ROUTE_RENDER_WAIT)).getByRole("rowheader", {
			name: /Personal workflow/u,
		}),
	);
	const details = within(await screen.findByRole("region", { name: "Details" }));
	await userEvent.click(details.getByRole("button", { name: "Check the change" }));
	await details.findByText("An incomplete reply", {}, ROUTE_RENDER_WAIT);
	details.getByText("problems");
	details.getByText("issue 42 · Hephaestus has no access to it.");
	await userEvent.click(details.getByRole("combobox", { name: "Recorded details" }));
	await userEvent.click(await screen.findByRole("option", { name: "Note" }));
	await details.findByText("The evidence expired.");
	expect(details.queryByText("An incomplete reply")).toBeNull();
	expect(details.queryByText(/issue 42/u)).toBeNull();
});
