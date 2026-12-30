import { screen, within, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeAll, expect, it, vi } from "vitest";
import { z } from "zod";
import type { RunSummary } from "@/api/types.gen";
import { reviewDetail } from "@/areas/reviews/admin/practice-reviews/fixtures";
import closed from "@/areas/reviews/admin/workflows/closed-issue.fixture.json";
import graph from "@/areas/reviews/admin/workflows/default.fixture.json";
import { server } from "@/mocks/server";
import { OVERVIEW_FIXTURE } from "@/stories/practice-profile-story-mock-data";
import { FakeEventSource } from "@/test/fake-event-source";
import { loadRouteCode, renderRouteAtWithRouter, ROUTE_RENDER_WAIT } from "@/test/router-harness";
import { reviewHandlers } from "./practices/reviews/-reviews-server";

const root = "/w/acme/admin/runs";
const run = "9449e7ad-c954-4f34-8397-0ec7575a92bd";
const review = reviewDetail();
const route = `${root}/${review.id}/${run}`;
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
beforeAll(async () => loadRouteCode(root, route), ROUTE_RENDER_WAIT.timeout);
it("shows only operational facts for Mentor activity, even when a response contains more", async () => {
	server.use(
		http.get("*/workspaces/acme/runs", () =>
			HttpResponse.json({
				page: 0,
				totalPages: 1,
				totalElements: 2,
				content: [
					summary,
					{
						...summary,
						kind: "mentor",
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
	table.getByText("Mentor activity");
	expect(table.queryByText(/Personal words|Private workflow|Private conversation/u)).toBeNull();
	expect(table.getByRole("link", { name: "Open Run" }).getAttribute("href")).toBe(route);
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
	await screen.findByText("Read README.md, lines 3–9.");
	const stream = [...FakeEventSource.instances]
		.reverse()
		.find((source) => source.url.endsWith(`/runs/${run}/live`));
	expect(stream).toBeDefined();
	let after: string | null = null;
	server.use(
		http.get("*/workspaces/acme/runs/:run/events", ({ request }) => {
			after = new URL(request.url).searchParams.get("cursor");
			return new HttpResponse(null, { status: 403 });
		}),
	);
	stream?.fail();
	await screen.findByText("Couldn’t load this review", {}, ROUTE_RENDER_WAIT);
	expect(after).toBe("3");
	expect(screen.queryByText("Read README.md, lines 3–9.")).toBeNull();
	await waitFor(() => expect(stream?.closed).toBe(true));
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

it("compares saved answers for the selected practice and requests both versions", async () => {
	const caseId = "e0ff2acf-1355-4333-a1f6-d203ea1ecdd7";
	const requests: unknown[] = [];
	server.use(
		http.post("*/workspaces/acme/calibration/workflow", () => HttpResponse.json(view)),
		http.get("*/workspaces/acme/practice-trials/cases", () =>
			HttpResponse.json({
				content: [
					{
						caseRef: caseId,
						capturedAt: start,
						expiresAt: end,
						reference: review.item.reference,
						expected: { outcome: "MET", setAt: start, expectationVersion: start.toISOString() },
					},
				],
			}),
		),
		http.get("*/workspaces/acme/calibration/cases/:caseId/reports", ({ request }) => {
			expect(new URL(request.url).searchParams.get("practiceVersion")).toBe("72");
			const report = {
				caseId,
				run,
				review: review.id,
				state: "COMPLETED",
				limits: [],
				gains: [],
				regressions: [],
				steps: [],
				finding: "tested",
				mode: "full",
				practiceVersion: "72",
			};
			return HttpResponse.json([
				{
					...report,
					version: "420",
					pairs: [{ after: "NOT_MET", afterSummary: "Previous answer" }],
				},
				{
					...report,
					version: "429",
					costUsd: 0.07,
					steps: [{ state: "reused" }],
					finding: "repaired",
					pairs: [{ after: "MET", afterSummary: "New answer" }],
				},
			]);
		}),
		http.post("*/workspaces/acme/calibration/tryVersion", async ({ request }) => {
			requests.push(await request.json());
			return HttpResponse.json({});
		}),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter("/w/acme/admin/workflows/default");
	await userEvent.click(await screen.findByRole("tab", { name: "Tests" }, ROUTE_RENDER_WAIT));
	await screen.findByText("Now right");
	const table = within(screen.getByRole("table", { name: "Saved cases" }));
	await userEvent.click(table.getByRole("button"));
	screen.getByText("Previous answer");
	screen.getByText("New answer");
	screen.getByText("Confirmed fix");
	screen.getByText(/Cost \$0.07.*1 reused/u);
	await userEvent.click(screen.getByRole("button", { name: "Run test" }));
	await waitFor(() => expect(requests).toHaveLength(2));
	const expected = { workflow: "default", practiceVersion: "72", caseId, mode: "full" };
	expect(requests).toMatchObject([
		{ ...expected, version: "420" },
		{ ...expected, version: "429" },
	]);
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
		http.get("*/workspaces/acme/practice-profile/overview", () =>
			HttpResponse.json(OVERVIEW_FIXTURE),
		),
		http.get("*/workspaces/acme/conversation", () =>
			HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
		),
	];
}
it("follows a private activity run and searches across conversation pages to the matching thread", async () => {
	const searchRequests: (string | null)[] = [];
	server.use(
		...personalHandlers(),
		http.get("*/workspaces/acme/mentor/activity", () =>
			HttpResponse.json({
				content: [
					{
						position: 1,
						kind: "task",
						state: "finished",
						conversation: room.id,
						review: review.id,
						run,
						cause: { source: "user", id: "message", at: start },
					},
				],
			}),
		),
		http.get("*/workspaces/acme/conversations", () => HttpResponse.json([room])),
		http.get("*/workspaces/acme/conversations/search", ({ request }) => {
			const params = new URL(request.url).searchParams;
			searchRequests.push(params.get("query"));
			return searchPage(params.get("cursor"));
		}),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter("/w/acme/mentor");
	const link = await screen.findByRole("link", { name: "Open run" }, ROUTE_RENDER_WAIT);
	expect(link.getAttribute("href")).toBe(`/w/acme/my-reviews/${review.id}/runs/${run}`);
	await userEvent.click(screen.getByRole("tab", { name: "Conversations" }));
	await userEvent.type(
		await screen.findByRole("textbox", { name: "Search messages" }),
		"planning{Enter}",
	);
	await screen.findByText("1 match · Partial results");
	await userEvent.click(screen.getByRole("button", { name: "More matches" }));
	await screen.findByText("2 matches");
	expect(screen.queryByRole("button", { name: "More matches" })).toBeNull();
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
	{ audience: "OPERATIONAL", kind: "mentor" },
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

it("keeps Guidance in the same session through a stop and resume", async () => {
	const sessionId = "a4af694e-a2c2-48f6-bc13-2e12d1337717";
	const commands: unknown[] = [];
	const respond = (state: string, text: string) =>
		HttpResponse.json({ sessionId, state, messages: [{ position: 1, text }] });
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
	expect(commands).toMatchObject([{ sessionId, text }, { sessionId }, { sessionId }]);
});

it("reads personal steps from the member route without an admin request", async () => {
	const memberRun = `/w/acme/my-reviews/${review.id}/runs/${run}`;
	const trace = {
		review,
		item: review.item,
		live: { ...review.live, status: "RUNNING" },
		events: [],
		results: [],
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
	};
	const endpoint = `*/workspaces/acme/my-reviews/${review.id}/runs/${run}`;
	const cursors: (string | null)[] = [];
	const repeated = "b9de9d01-715d-4c5a-acdd-6cffb15268f0";
	let stopped = false;
	server.use(
		http.post(`${endpoint}/stop`, () => {
			stopped = true;
			return new HttpResponse(null, { status: 204 });
		}),
		http.post(`${endpoint}/targets/mine/again`, () => HttpResponse.json({ reviewId: repeated })),
		http.get(`${endpoint}/page`, () =>
			HttpResponse.json({
				canStop: !stopped,
				availability: "available",
				graph: {
					name: "Test workflow",
					sequence: [{ id: "change", label: "Read changes", kind: "read", body: [] }],
				},
			}),
		),

		...personalHandlers(),
		http.get(`*/workspaces/acme/my-reviews/${review.id}`, () => HttpResponse.json(trace)),
		http.get("*/workspaces/acme/my-reviews", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces/acme/practices/items/:item/own-trace", () => HttpResponse.json(trace)),
		http.get("*/workspaces/acme/my-reviews/:review/calls", () =>
			HttpResponse.json({ reviewId: review.id, calls: [], workflows: [], contentState: "SHOWN" }),
		),
		http.get(`${endpoint}/events`, ({ request }) => {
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
		http.get(`${endpoint}/steps/private`, () =>
			HttpResponse.json({ state: "available", value: "Read the personal record." }),
		),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter(`/w/acme/my-reviews?review=${review.id}/${review.item.id}`);
	const link = await screen.findByRole("link", { name: "Open Run" }, ROUTE_RENDER_WAIT);
	expect(link.getAttribute("href")).toBe(memberRun);
	await userEvent.click(link);
	const check = await screen.findByRole(
		"button",
		{ name: "Add a regression test · Test workflow · Not reviewed" },
		ROUTE_RENDER_WAIT,
	);
	await userEvent.click(
		await screen.findByRole("rowheader", { name: /Read changes/u }, ROUTE_RENDER_WAIT),
	);
	await screen.findByText("Read the personal record.");
	const live = FakeEventSource.instances.find((source) => source.url.endsWith(`/runs/${run}/live`));
	expect(live).toBeDefined();
	live?.emit("changed", "refresh");
	await waitFor(() => expect(cursors).toStrictEqual([null, "1", "2", "4"]));
	await userEvent.click(screen.getByRole("button", { name: "Close details" }));
	expect(screen.queryByText("Read the personal record.")).toBeNull();
	await userEvent.click(screen.getByRole("button", { name: "Cancel review" }));
	const confirm = within(await screen.findByRole("alertdialog", { name: "Cancel review?" }));
	await userEvent.click(confirm.getByRole("button", { name: "Cancel review" }));
	await waitFor(() => expect(stopped).toBe(true));
	await userEvent.click(check);
	await userEvent.click(await screen.findByRole("button", { name: "Run again" }));
	const next = await screen.findByRole("link", { name: "Open new review" });
	expect(next.getAttribute("href")).toBe(`/w/acme/reviews/${repeated}`);
});

it("saves the server revision of each expected answer without rounding it to milliseconds", async () => {
	const id = "c13d623c-7845-47fd-a144-a97a88d9ad4b";
	const expectationVersion = "2026-03-21T08:20:00.123456Z";
	const setting = {
		...view.setting,
		mode: "automatic",
		revision: 4,
		maxCostUsd: 5,
		cases: [{ id, expectationVersion }],
	};
	const changes: unknown[] = [];
	server.use(
		http.post("*/workspaces/acme/calibration/workflow", () =>
			HttpResponse.json({ ...view, setting }),
		),
		http.get("*/workspaces/acme/practice-trials/cases", () =>
			HttpResponse.json({
				content: [
					{
						caseRef: id,
						capturedAt: start,
						expiresAt: end,
						reference: review.item.reference,
						expected: { outcome: "MET", setAt: expectationVersion, expectationVersion },
					},
				],
			}),
		),
		http.get("*/workspaces/acme/calibration/cases/:caseId/reports", () => HttpResponse.json([])),
		http.post("*/workspaces/acme/calibration/setting", async ({ request }) => {
			changes.push(await request.json());
			return HttpResponse.json({ ...view, setting, state: "saved" });
		}),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter("/w/acme/admin/workflows/default");
	await userEvent.click(await screen.findByRole("tab", { name: "Tests" }, ROUTE_RENDER_WAIT));
	await screen.findByRole("table", { name: "Saved cases" });
	await userEvent.click(screen.getByRole("button", { name: /Automatic adoption · On/u }));
	await userEvent.click(screen.getByRole("button", { name: "Save automatic adoption" }));
	await waitFor(() => expect(changes).toStrictEqual([setting]));
	await userEvent.click(screen.getByRole("button", { name: "Clear case selection" }));
	expect(
		screen.getByRole("button", { name: "Save automatic adoption" }).hasAttribute("disabled"),
	).toBe(true);
});

it("keeps a conflicting edit and retries with the recorded draft revision", async ({
	onTestFinished,
}) => {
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
				return HttpResponse.json({ ...view, state: "conflict" });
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
	await screen.findByText(/We could not save the draft/u);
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
});

it("keeps a sibling result when the model returned an invalid answer and lists all calls", async () => {
	const ids = ["failure", "result"];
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
						target: "result",
						run,
						practiceId: 2,
						practiceVersionId: 13,
						state: "result",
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
	const results = within(
		await screen.findByRole("table", { name: "Review results" }, ROUTE_RENDER_WAIT),
	);
	results.getByRole("button", { name: "Check access · Default · Met" });
	await results.findByText("Check the practice · The answer did not meet the requirements.");
	await userEvent.click(
		results.getByRole("button", { name: "Include tests · Default · Not reviewed" }),
	);
	await screen.findByText(/Example model · Failed/u);
	screen.getByText(/Example model · Response received/u);
});

it("waits for the latest activity page to stop the current task generation", async () => {
	const cause = { at: start, id: "message", source: "user" };
	const task = {
		task: "t1",
		state: "running",
		generation: 1,
		source: "42",
		revision: "one",
		cause,
		conversation: room.id,
		latestInstruction: { message: "1", text: "Look at the test." },
	};
	const entry = { position: 1, conversation: room.id, kind: "task", state: "running", cause, task };
	const changes: unknown[] = [];
	const cursors: (string | null)[] = [];
	server.use(
		...personalHandlers(),
		http.get("*/workspaces/acme/mentor/activity", ({ request }) => {
			const params = new URL(request.url).searchParams;
			expect(params.has("after")).toBe(false);
			const cursor = params.get("cursor");
			cursors.push(cursor);
			const pages = new Map([
				[null, { content: [entry], nextCursor: "1" }],
				["1", { content: [{ ...entry, position: 2, task: { ...task, generation: 2 } }] }],
			]);
			return HttpResponse.json(pages.get(cursor));
		}),
		http.patch("*/workspaces/acme/mentor/tasks/t1", async ({ request }) => {
			changes.push(await request.json());
			return HttpResponse.json({});
		}),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter("/w/acme/mentor");
	const more = await screen.findByRole(
		"button",
		{ name: "More recent activity" },
		ROUTE_RENDER_WAIT,
	);
	expect(screen.queryByRole("button", { name: "Stop task" })).toBeNull();
	await userEvent.click(more);
	await userEvent.click(await screen.findByRole("button", { name: "Stop task" }));
	await waitFor(() =>
		expect(changes).toMatchObject([{ generation: 2, conversation: room.id, cancel: true }]),
	);
	expect(cursors.slice(0, 2)).toStrictEqual([null, "1"]);
});
it("pauses and resumes an automation using successive versions", async () => {
	const automation = {
		id: run,
		version: 1,
		conversation: "main",
		state: "enabled",
		trigger: { event: "checks", work: "42" },
		stop: { kind: "untilCanceled" },
		instruction: "Let me know when checks pass.",
	};
	const changes: unknown[] = [];
	const rules = [
		automation,
		{ ...automation, state: "paused", version: 2 },
		{ ...automation, version: 3 },
	];
	server.use(
		...personalHandlers(),
		http.get("*/workspaces/acme/mentor/activity", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces/acme/mentor/automations", () =>
			HttpResponse.json([rules[changes.length]]),
		),
		http.put("*/workspaces/acme/mentor/automations/:id", async ({ request }) => {
			changes.push(await request.json());
			return HttpResponse.json({});
		}),
		...reviewHandlers(),
	);
	renderRouteAtWithRouter("/w/acme/mentor");
	await userEvent.click(await screen.findByRole("tab", { name: "Automations" }, ROUTE_RENDER_WAIT));
	await userEvent.click(await screen.findByRole("button", { name: "Pause" }));
	await userEvent.click(await screen.findByRole("button", { name: "Resume" }));
	await waitFor(() => expect(changes).toStrictEqual(rules.slice(1)));
});
