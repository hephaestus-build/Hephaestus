import assert from "node:assert/strict";
import { mock, test } from "node:test";
import { setImmediate } from "node:timers/promises";

import type {
	HostBoardReview,
	HostBoardReviewRequest,
	HostBoardReviewSummary,
	HostCapturedVersion,
	HostCaptureRequest,
	HostWorkflowChoice,
	HostWorkspace,
} from "./api/types.gen.ts";
import type { SelectionDocument } from "./capture.ts";
import type { Answer, Problem } from "./host-session.ts";
import { isolated } from "./isolated.ts";
import { createReviewFlow, newRequestKey } from "./review-flow.ts";
import { textElements } from "./review-view.ts";

const BOARD = "7d3f2a10-0000-4000-8000-000000000001";
const OTHER_BOARD = "7d3f2a10-0000-4000-8000-000000000002";
const autumn: HostWorkspace = {
	slug: "autumn",
	name: "Autumn",
	boardReviews: true,
	managesPractices: false,
};
const winter: HostWorkspace = {
	slug: "winter",
	name: "Winter",
	boardReviews: true,
	managesPractices: false,
};
const flows: HostWorkflowChoice = { key: "one-flow", name: "Show one flow" };
const names: HostWorkflowChoice = { key: "named-steps", name: "Name each step" };
const version: HostCapturedVersion = {
	created: true,
	versionId: "v-4",
	capturedAt: "2026-12-10T12:00:00Z",
	expiresAt: "2027-03-10T12:00:00Z",
};
const boardReference = {
	availability: "AVAILABLE",
	origin: { sourceKey: "submission:FIGMA", provider: "FIGMA", name: "Figma" },
	kind: "figma.board",
	id: "17",
	noun: { one: "board", many: "boards" },
} satisfies HostBoardReviewSummary["reference"];
const running: HostBoardReviewSummary = {
	reviewId: "r-1",
	reference: boardReference,
	createdAt: "2026-12-10T12:00:00Z",
	statusText: "Review is running",
	closed: false,
};
const written: HostBoardReviewSummary = {
	...running,
	statusText: "Review complete",
	closed: true,
	feedback: {
		feedbackId: "f-1",
		text: "Join the two flows.",
		writtenAt: "2026-12-10T12:05:00Z",
		findingVersionIds: ["p-1"],
	},
};
const earlier: HostBoardReviewSummary = {
	...written,
	reviewId: "r-0",
	createdAt: "2026-12-09T12:00:00Z",
};
const check: HostBoardReview["checks"][number] = {
	checkId: "o-1",
	question: "Does the board show one flow?",
	outcome: "NOT_MET",
	answerText: "Two flows",
	explanation: "Two flows start here.",
	recordedAt: "2026-12-10T12:04:00Z",
	citations: [
		{ elementId: "1:3/0/0", label: "Table, row 1" },
		{ elementId: "1:3/0/1", label: "Table, row 1" },
		{ elementId: "1:2" },
	],
};
const met: HostBoardReview["checks"][number] = {
	...check,
	checkId: "o-2",
	question: "Does each step have a name?",
	outcome: "MET",
	answerText: "Every step",
	citations: [],
};
/** A count has no expectation that it can meet. */
const counted: HostBoardReview["checks"][number] = {
	checkId: "o-3",
	question: "How many steps have an owner?",
	answerText: "3 of 5 steps",
	recordedAt: check.recordedAt,
	citations: [],
};
const finding: HostBoardReview["findings"][number] = {
	findingVersionId: "p-1",
	severity: "MINOR",
	severityText: "Minor",
	statement: "The two flows never meet.",
	explanation: "A reader cannot tell which one is the plan.",
	checkIds: ["o-1"],
	citations: [{ elementId: "1:2", label: "Start" }],
};
const praise: HostBoardReview["findings"][number] = {
	findingVersionId: "p-2",
	statement: "Each step says who acts.",
	checkIds: ["o-2"],
	citations: [],
};
const document: SelectionDocument = {
	normalizer: "figma-selection/1",
	elements: [{ id: "1:2", kind: "sticky", parent: null, text: "Idée 🙂 <b>bold</b>" }],
	limitations: [],
};
const preview = { document, extent: "WHOLE_PAGE", tooLarge: false } as const;

const ok = <T>(value: T): Answer<T> => ({ ok: true, value });
const refused = (problem: Problem): Answer<never> => ({ ok: false, problem });
const documented = (status: number, slug: string, detail = "The server's reason."): Problem => ({
	status,
	slug,
	detail,
});
const local = (time: string) =>
	new Date(time).toLocaleString(undefined, { dateStyle: "medium", timeStyle: "short" });

function setup() {
	let time = 0;
	let keys = 0;
	const sleepers: { delay: number; resolve: () => void }[] = [];
	/** The reviews that Hephaestus has, by workspace and board key, the newest first. */
	const stored = new Map<string, HostBoardReviewSummary[]>();
	const session = {
		listWorkflows: mock.fn(
			async (_slug: string) => ok([flows, names]) as Answer<HostWorkflowChoice[]> | undefined,
		),
		submitBoard: mock.fn(
			async (_slug: string, _body: HostCaptureRequest, _cancel?: AbortSignal) =>
				ok(version) as Answer<HostCapturedVersion> | undefined,
		),
		requestReview: mock.fn(async (slug: string, _body: HostBoardReviewRequest) => {
			const sent = session.submitBoard.mock.calls.at(-1)?.arguments[1];
			assert.ok(sent);
			const key = `${slug} ${sent.sourceKey}`;
			stored.set(key, [running, ...(stored.get(key) ?? [])]);
			return ok({ reviewId: "r-1" }) as Answer<{ reviewId: string }> | undefined;
		}),
		listReviews: mock.fn(
			async (slug: string, key: string) =>
				ok(stored.get(`${slug} ${key}`) ?? []) as Answer<HostBoardReviewSummary[]> | undefined,
		),
		readReview: mock.fn(async (slug: string, key: string, reviewId: string) => {
			const review = stored
				.get(`${slug} ${key}`)
				?.find((candidate) => candidate.reviewId === reviewId);
			const found: Answer<HostBoardReview> | undefined =
				review === undefined
					? refused({ status: 404 })
					: ok({
							review,
							checks: review.feedback === undefined ? [] : [check, met, counted],
							findings: review.feedback === undefined ? [] : [finding, praise],
							...(review.feedback === undefined
								? { checksText: "None yet." }
								: { notReadText: "Images were not read." }),
						});
			return found;
		}),
		deleteBoard: mock.fn(async (key: string) => {
			for (const held of stored.keys()) {
				if (held.endsWith(` ${key}`)) {
					stored.delete(held);
				}
			}
			return ok(undefined) as Answer<unknown> | undefined;
		}),
	};
	const reloadWorkspaces = mock.fn();
	const claimBoard = mock.fn(async (): Promise<string | undefined> => BOARD);
	const markBoard = mock.fn((_as: "fresh" | "renamed", _seen: string) => {
		/* The tests read what it was given. */
	});
	const reviewed = mock.fn((_node: string) => {
		/* The tests read what it was given. */
	});
	const flow = createReviewFlow({
		session,
		render() {
			/* The tests read the view. */
		},
		claimBoard,
		markBoard,
		reviewed,
		reloadWorkspaces,
		now: () => time,
		async wait(delay, signal) {
			// oxlint-disable-next-line promise/avoid-new -- A test clock the test advances by hand.
			await new Promise<void>((resolve) => {
				const sleeper = { delay, resolve };
				sleepers.push(sleeper);
				signal.addEventListener(
					"abort",
					() => {
						sleepers.splice(sleepers.indexOf(sleeper), 1);
						resolve();
					},
					{ once: true },
				);
			});
		},
		newKey: () => `key-${(keys += 1)}`,
	});
	return {
		flow,
		session,
		stored,
		reloadWorkspaces,
		claimBoard,
		markBoard,
		reviewed,
		sleepers,
		/** Wakes the oldest sleeper after its delay. */
		async tick() {
			await setImmediate();
			const sleeper = sleepers.shift();
			assert.ok(sleeper, "the poll is sleeping");
			time += sleeper.delay;
			sleeper.resolve();
			await setImmediate();
			return sleeper.delay;
		},
		bodies: () => session.submitBoard.mock.calls.map((call) => call.arguments[1]),
		/** How often the panel read the list of a board's reviews. */
		reads: () => session.listReviews.mock.callCount(),
	};
}

type Harness = ReturnType<typeof setup>;

/** Connects on a board, and shows the preview. A board that was never sent has no key. */
async function ready(h: Harness, workspaces: HostWorkspace[] = [autumn], key?: string) {
	h.flow.setBoard(key === undefined ? undefined : { key });
	h.flow.setWorkspaces(workspaces);
	await setImmediate();
	h.flow.setPreview(preview);
}

const texts = (lines: readonly { text: string }[] = []) => lines.map(({ text }) => text);

await test("a closed review without feedback says why it shows no check", async () => {
	const h = setup();
	h.stored.set(`autumn ${BOARD}`, [{ ...running, closed: true, statusText: "Review failed" }]);
	await ready(h, [autumn], BOARD);
	assert.deepEqual(texts(h.flow.view().reviews[0]?.lines), ["Review failed", "None yet."]);
});

await test("a workspace member sees board feedback, the findings and the checks, whoever asked", async () => {
	const h = setup();
	h.stored.set(`autumn ${BOARD}`, [written]);
	await ready(h, [autumn], BOARD);
	const [card] = h.flow.view().reviews;
	assert.equal(card?.time, `FigJam ${isolated("board")} · ${local(written.createdAt)}`);
	assert.deepEqual(texts(card.lines), ["Join the two flows."]);
	assert.deepEqual(texts(card.checks), [
		"The two flows never meet.",
		"Minor",
		"A reader cannot tell which one is the plan.",
		"On the board",
		isolated("Start"),
		"Show in file",
		"Each step says who acts.",
		"Does the board show one flow?",
		"Two flows",
		"Two flows start here.",
		"On the board",
		`${isolated("Table, row 1")} · 1 of 2`,
		`${isolated("Table, row 1")} · 2 of 2`,
		"An unnamed element",
		"Show in file",
		"Does each step have a name?",
		"Every step",
		"Two flows start here.",
		"How many steps have an owner?",
		"3 of 5 steps",
		"Images were not read.",
	]);
	assert.equal(h.session.submitBoard.mock.callCount(), 0);
	assert.equal(h.sleepers.length, 0);
});

await test("an unavailable board reveals no name, and a removed board keeps its recorded name", async () => {
	const h = setup();
	h.stored.set(`autumn ${BOARD}`, [
		{ ...written, reference: { availability: "UNAVAILABLE" } },
		{ ...earlier, reference: { ...boardReference, availability: "REMOVED", title: "Sprint plan" } },
	]);
	await ready(h, [autumn], BOARD);
	assert.deepEqual(
		h.flow.view().reviews.map((card) => card.time),
		[
			`Work unavailable · ${local(written.createdAt)}`,
			`FigJam ${isolated("board")} · ${isolated("Sprint plan")} · Removed · ${local(earlier.createdAt)}`,
		],
	);
});

await test("each named citation selects its own node, including when names repeat", async () => {
	const h = setup();
	h.stored.set(`autumn ${BOARD}`, [written]);
	const citations = [
		{ elementId: "1:4", label: "Exit" },
		{ elementId: "1:5", label: "Exit" },
		{ elementId: "1:6", label: "Start" },
	];
	h.session.readReview.mock.mockImplementationOnce(async () =>
		ok({ review: written, checks: [{ ...check, citations }], findings: [] }),
	);
	await ready(h, [autumn], BOARD);
	assert.deepEqual(
		h.flow.view().reviews[0]?.checks.filter(({ tag }) => tag === "button"),
		[
			{ tag: "button", text: `Show ${isolated("Exit")} · 1 of 2`, nodes: ["1:4"] },
			{ tag: "button", text: `Show ${isolated("Exit")} · 2 of 2`, nodes: ["1:5"] },
			{ tag: "button", text: `Show ${isolated("Start")}`, nodes: ["1:6"] },
			{ tag: "button", text: "Show in file", nodes: ["1:4", "1:5", "1:6"] },
		],
	);
});

await test("Show in file selects the table of a cited cell once, and each other element", async () => {
	const h = setup();
	h.stored.set(`autumn ${BOARD}`, [written]);
	await ready(h, [autumn], BOARD);
	assert.deepEqual(
		h.flow.view().reviews[0]?.checks.filter(({ tag }) => tag === "button"),
		[
			{ tag: "button", text: "Show in file", nodes: ["1:2"] },
			{ tag: "button", text: "Show in file", nodes: ["1:3", "1:2"] },
		],
	);
});

await test("an earlier review shows its time, and its content once the member opens it", async () => {
	const h = setup();
	h.stored.set(`autumn ${BOARD}`, [written, earlier]);
	await ready(h, [autumn], BOARD);
	const closed = h.flow.view().reviews[1];
	assert.deepEqual(closed, {
		reviewId: "r-0",
		time: `FigJam ${isolated("board")} · ${local(earlier.createdAt)}`,
		open: false,
		lines: [],
		checks: [],
	});
	assert.equal(h.session.readReview.mock.callCount(), 1);
	await h.flow.showReview("r-0", true);
	assert.deepEqual(texts(h.flow.view().reviews[1]?.lines), ["Join the two flows."]);
	await h.flow.showReview("r-0", false);
	await h.flow.showReview("r-0", true);
	assert.equal(h.session.readReview.mock.callCount(), 2);
});

await test("the submission is exactly the previewed document with the board's key, then its review is requested", async () => {
	const h = setup();
	await ready(h);
	h.flow.chooseWorkflow("named-steps", false);
	await h.flow.submit();
	const [body] = h.bodies();
	assert.ok(body);
	assert.deepEqual(body, {
		requestKey: "key-1",
		kind: "figma.board",
		normalizer: "figma-selection/1",
		document: Buffer.from(JSON.stringify(document)).toString("base64"),
		sourceKey: BOARD,
		extent: "WHOLE_PAGE",
	});
	assert.equal(h.session.submitBoard.mock.calls[0]?.arguments[0], "autumn");
	assert.deepEqual(h.session.requestReview.mock.calls[0]?.arguments, [
		"autumn",
		{ versionId: "v-4", workflows: ["one-flow"] },
	]);
	const view = h.flow.view();
	assert.deepEqual(texts(view.reviews[0]?.lines), ["Review is running"]);
	assert.equal(view.announcement, "Review is running");
	assert.equal(view.message, "");
	assert.equal(view.locked, false);
});

await test("a board gets its key with the first submission and keeps it for the next", async () => {
	const h = setup();
	await ready(h);
	assert.equal(h.reads(), 0);
	await h.flow.submit();
	h.flow.setBoard({ key: BOARD });
	await h.flow.submit();
	assert.deepEqual(
		h.bodies().map(({ sourceKey }) => sourceKey),
		[BOARD, BOARD],
	);
});

await test("a board that Figma does not mark is not sent", async () => {
	const h = setup();
	h.claimBoard.mock.mockImplementationOnce(async () => undefined);
	await ready(h);
	await h.flow.submit();
	assert.match(
		h.flow.view().message,
		/did not let Hephaestus mark this board, so we sent nothing/u,
	);
	assert.equal(h.session.submitBoard.mock.callCount(), 0);
	assert.equal(h.flow.view().canSubmit, true);
});

await test("a selection that changes while the board gets its key is not sent", async () => {
	const h = setup();
	h.claimBoard.mock.mockImplementationOnce(async () => {
		h.flow.setPreview({ ...preview, extent: "PART_OF_PAGE" });
		return BOARD;
	});
	await ready(h);
	await h.flow.submit();
	assert.match(h.flow.view().message, /changed before we sent it, so we sent nothing/u);
	assert.equal(h.session.submitBoard.mock.callCount(), 0);
});

await test("a change of the preview cancels a submission that is not sent yet", async () => {
	const h = setup();
	await ready(h);
	h.session.submitBoard.mock.mockImplementationOnce(async (_slug, _body, cancel) => {
		assert.equal(cancel?.aborted, false);
		h.flow.setPreview(undefined);
		assert.equal(cancel.aborted, true);
		return refused({ status: 0, slug: "not-sent" });
	});
	await h.flow.submit();
	assert.match(h.flow.view().message, /changed before we sent it, so we sent nothing/u);
	assert.equal(h.session.requestReview.mock.callCount(), 0);
});

await test("a too large or missing preview, no workflow, and a workspace without boards send nothing", async () => {
	const h = setup();
	await ready(h);
	assert.equal(h.flow.view().canSubmit, true);
	h.flow.setPreview({ ...preview, tooLarge: true });
	assert.equal(h.flow.view().canSubmit, false);
	h.flow.setPreview(undefined);
	assert.equal(h.flow.view().canSubmit, false);
	h.flow.setPreview(preview);
	h.flow.chooseWorkflow("one-flow", false);
	h.flow.chooseWorkflow("named-steps", false);
	assert.equal(h.flow.view().canSubmit, false);
	await h.flow.submit();
	assert.equal(h.session.submitBoard.mock.callCount(), 0);

	const off = setup();
	off.stored.set(`autumn ${BOARD}`, [written]);
	await ready(off, [{ ...autumn, boardReviews: false }], BOARD);
	assert.equal(off.flow.view().canSubmit, false);
	assert.match(off.flow.view().message, /takes no boards/u);
	assert.equal(off.flow.view().form, false);
	assert.equal(off.flow.view().reviews.length, 1);

	const none = setup();
	none.session.listWorkflows.mock.mockImplementation(async () => ok([]));
	await ready(none);
	assert.equal(none.flow.view().canSubmit, false);
	assert.equal(none.flow.view().form, false);
	assert.equal(none.flow.view().message, "This workspace has no workflow that reviews a board.");
	const admin = setup();
	admin.session.listWorkflows.mock.mockImplementation(async () => ok([]));
	await ready(admin, [{ ...autumn, managesPractices: true }]);
	assert.match(
		admin.flow.view().message,
		/Open a practice in Learning to check boards against it/u,
	);
});

await test("a review asks for at most 50 workflows", async () => {
	const h = setup();
	h.session.listWorkflows.mock.mockImplementation(async () =>
		ok(Array.from({ length: 51 }, (_, index) => ({ key: `w${index}`, name: `W${index}` }))),
	);
	await ready(h);
	assert.equal(h.flow.view().workflows.filter(({ checked }) => checked).length, 50);
	assert.equal(h.flow.view().canSubmit, true);
	h.flow.chooseWorkflow("w50", true);
	assert.equal(h.flow.view().canSubmit, false);
});

await test("several workspaces: the one that knows the board is chosen, and none is guessed for a new board", async () => {
	const h = setup();
	h.stored.set(`winter ${BOARD}`, [written]);
	await ready(h, [autumn, winter], BOARD);
	assert.equal(h.flow.view().workspace, "winter");
	assert.equal(h.flow.view().reviews.length, 1);

	const fresh = setup();
	await ready(fresh, [autumn, winter]);
	let view = fresh.flow.view();
	assert.equal(view.workspace, "");
	assert.equal(view.canSubmit, false);
	assert.deepEqual(
		view.workspaces.map(({ label }) => label),
		["Choose a workspace", isolated("Autumn"), isolated("Winter")],
	);
	assert.equal(fresh.reads(), 0);
	fresh.flow.chooseWorkspace("autumn");
	await setImmediate();
	view = fresh.flow.view();
	assert.equal(view.canSubmit, true);
	assert.equal(view.workspaces.length, 2);
});

await test("the member's choice of a workspace wins over a slow search for the board", async () => {
	const h = setup();
	h.stored.set(`winter ${BOARD}`, [written]);
	let answer: ((value: Answer<HostBoardReviewSummary[]>) => void) | undefined;
	h.session.listReviews.mock.mockImplementationOnce(
		async () =>
			// oxlint-disable-next-line promise/avoid-new -- Hold the answer while the member chooses.
			new Promise((resolve) => {
				answer = resolve;
			}),
	);
	await ready(h, [winter, autumn], BOARD);
	h.flow.chooseWorkspace("autumn");
	answer?.(ok([written]));
	await setImmediate();
	assert.equal(h.flow.view().workspace, "autumn");
	assert.deepEqual(h.flow.view().reviews, []);
	h.flow.setBoard({ key: OTHER_BOARD });
	h.flow.setBoard({ key: BOARD });
	await setImmediate();
	assert.equal(h.flow.view().workspace, "autumn");
});

await test("another board shows only its own feedback, and stops the reading of the one before", async () => {
	const h = setup();
	h.stored.set(`autumn ${BOARD}`, [running]);
	h.stored.set(`autumn ${OTHER_BOARD}`, [{ ...written, reviewId: "r-2" }]);
	await ready(h, [autumn], BOARD);
	assert.equal(h.sleepers.length, 1);
	h.flow.setBoard({ key: OTHER_BOARD });
	assert.deepEqual(h.flow.view().reviews, []);
	await setImmediate();
	assert.equal(h.sleepers.length, 0);
	assert.equal(h.flow.view().reviews[0]?.reviewId, "r-2");
	h.flow.setBoard(undefined);
	await setImmediate();
	assert.deepEqual(h.flow.view().reviews, []);
	assert.equal(h.flow.view().workspace, "autumn");
});

await test("a board that the member leaves while it is sent still gets its review, and shows nothing on the next", async () => {
	const h = setup();
	h.stored.set(`autumn ${OTHER_BOARD}`, [{ ...written, reviewId: "r-2" }]);
	await ready(h, [autumn], BOARD);
	h.session.submitBoard.mock.mockImplementationOnce(async () => {
		h.flow.setBoard({ key: OTHER_BOARD });
		return ok(version);
	});
	await h.flow.submit();
	await setImmediate();
	assert.equal(h.session.requestReview.mock.callCount(), 1);
	const view = h.flow.view();
	assert.deepEqual(
		view.reviews.map(({ reviewId }) => reviewId),
		["r-2"],
	);
	assert.equal(view.message, "");
	assert.equal(view.locked, false);
});

const lost = async () => {
	throw new Error("The reply was lost.");
};

await test("a lost reply retries with the same request key, and any change makes a new one", async () => {
	const h = setup();
	await ready(h);
	h.session.submitBoard.mock.mockImplementationOnce(lost);
	await h.flow.submit();
	assert.match(h.flow.view().message, /could not reach Hephaestus/u);
	await h.flow.submit();
	// After a success the next intended submission is a new one.
	h.session.submitBoard.mock.mockImplementationOnce(lost);
	await h.flow.submit();
	// A note was added beside the selection: the same document is now a part of the page.
	h.flow.setPreview({ ...preview, extent: "PART_OF_PAGE" });
	await h.flow.submit();
	const keys = h.bodies().map(({ requestKey }) => requestKey);
	assert.equal(keys[0], keys[1]);
	assert.equal(new Set(keys).size, 3);
	assert.equal(h.bodies()[3]?.extent, "PART_OF_PAGE");
});

/** The answer of a call whose session ended. */
const signedOut = undefined;

await test("the request key stays when the member has to connect again, and a refused one is dropped", async () => {
	const h = setup();
	await ready(h);
	h.session.submitBoard.mock.mockImplementationOnce(async () => {
		h.flow.setWorkspaces(undefined);
		return signedOut;
	});
	await h.flow.submit();
	assert.equal(h.flow.view().visible, false);
	await ready(h);
	h.session.submitBoard.mock.mockImplementationOnce(async () =>
		refused(documented(409, "request-key-reused")),
	);
	await h.flow.submit();
	await h.flow.submit();
	const keys = h.bodies().map(({ requestKey }) => requestKey);
	assert.equal(keys[0], keys[1]);
	assert.notEqual(keys[1], keys[2]);
});

await test("a stored board whose review is refused offers Try again for the review only", async () => {
	const h = setup();
	await ready(h);
	h.session.requestReview.mock.mockImplementationOnce(async () =>
		refused({ status: 422, detail: "Choose an AI first." }),
	);
	h.flow.setPreview({ ...preview, root: "1:9" });
	await h.flow.submit();
	assert.equal(h.flow.view().message, "Choose an AI first. Select Try again to ask for feedback.");
	assert.equal(h.flow.view().retry, true);
	assert.equal(h.reviewed.mock.callCount(), 0);
	await h.flow.retry();
	assert.equal(h.session.submitBoard.mock.callCount(), 1);
	assert.deepEqual(
		h.session.requestReview.mock.calls[1]?.arguments,
		h.session.requestReview.mock.calls[0]?.arguments,
	);
	assert.equal(h.flow.view().retry, false);
	assert.deepEqual(h.reviewed.mock.calls[0]?.arguments, ["1:9"]);
});

await test("a refusal shows the server's reason, and a server fault gets a general sentence", async () => {
	const h = setup();
	await ready(h);
	h.session.submitBoard.mock.mockImplementationOnce(async () =>
		refused(
			documented(409, "board-reviews-off", "This workspace does not take board reviews now."),
		),
	);
	await h.flow.submit();
	assert.equal(h.flow.view().message, "This workspace does not take board reviews now.");
	h.session.submitBoard.mock.mockImplementationOnce(async () =>
		refused({ status: 502, detail: "upstream connect error" }),
	);
	await h.flow.submit();
	assert.match(h.flow.view().message, /could not store your board/u);
	h.session.requestReview.mock.mockImplementationOnce(async () => refused({ status: 502 }));
	await h.flow.submit();
	assert.match(h.flow.view().message, /did not start the review/u);
});

await test("a limit says when to try again, and a spent budget says whom to ask", async () => {
	const h = setup();
	await ready(h);
	h.session.submitBoard.mock.mockImplementationOnce(async () =>
		refused({ status: 429, retryAfterMs: 12_000 }),
	);
	await h.flow.submit();
	assert.match(h.flow.view().message, /in 12 seconds/u);
	h.session.requestReview.mock.mockImplementationOnce(async () =>
		refused({ status: 429, detail: "The monthly budget is spent. Ask an admin." }),
	);
	await h.flow.submit();
	assert.match(h.flow.view().message, /The monthly budget is spent\. Ask an admin\./u);
	h.session.requestReview.mock.mockImplementationOnce(async () =>
		refused({ status: 429, detail: "Too many requests.", retryAfterMs: 3_500_000 }),
	);
	await h.flow.retry();
	assert.match(h.flow.view().message, /Try again in 59 minutes\./u);
});

await test("a submission holds the choices, and its answer is dropped after a sign-out", async () => {
	const h = setup();
	await ready(h, [autumn, winter]);
	h.flow.chooseWorkspace("autumn");
	await setImmediate();
	let finish: ((answer: Answer<HostCapturedVersion>) => void) | undefined;
	h.session.submitBoard.mock.mockImplementationOnce(
		async () =>
			// oxlint-disable-next-line promise/avoid-new -- Hold the answer while the member acts.
			new Promise((resolve) => {
				finish = resolve;
			}),
	);
	const pending = h.flow.submit();
	await setImmediate();
	assert.equal(h.flow.view().locked, true);
	h.flow.chooseWorkspace("winter");
	h.flow.chooseWorkflow("one-flow", false);
	assert.equal(h.flow.view().workspace, "autumn");
	assert.equal(h.flow.view().workflows[0]?.checked, true);
	h.flow.setWorkspaces(undefined);
	finish?.(ok(version));
	await pending;
	assert.equal(h.session.requestReview.mock.callCount(), 0);
	assert.equal(h.flow.view().message, "");
	assert.equal(h.flow.view().locked, false);
});

await test("a workspace that is gone is never replaced, and its message stays", async () => {
	const h = setup();
	h.stored.set(`autumn ${BOARD}`, [written]);
	await ready(h, [autumn, winter], BOARD);
	h.session.submitBoard.mock.mockImplementationOnce(async () =>
		refused(documented(404, "unknown-workspace")),
	);
	await h.flow.submit();
	assert.equal(h.reloadWorkspaces.mock.callCount(), 1);
	h.flow.setWorkspaces([winter]);
	await setImmediate();
	const view = h.flow.view();
	assert.equal(view.workspace, "");
	assert.deepEqual(view.reviews, []);
	assert.equal(view.message, `Hephaestus no longer lists ${isolated("Autumn")} for you.`);
	assert.equal(view.canSubmit, false);
});

await test("the workflows are read again on Try again", async () => {
	const h = setup();
	h.session.listWorkflows.mock.mockImplementationOnce(async () => refused({ status: 502 }));
	await ready(h);
	assert.match(h.flow.view().message, /could not read the workflows/u);
	assert.equal(h.flow.view().retry, true);
	await h.flow.retry();
	assert.equal(h.flow.view().message, "");
	assert.equal(h.flow.view().canSubmit, true);
});

await test("the member deletes what they sent only after a second step", async () => {
	const h = setup();
	await ready(h);
	assert.equal(h.flow.view().deletion, "none");
	h.flow.setBoard({ key: BOARD });
	await h.flow.submit();
	assert.equal(h.flow.view().deletion, "offered");
	await h.flow.deleteSent();
	h.flow.askAgain("delete");
	assert.equal(h.flow.view().deletion, "asked");
	h.flow.askAgain(undefined);
	await h.flow.deleteSent();
	assert.equal(h.session.deleteBoard.mock.callCount(), 0);
	h.flow.askAgain("delete");
	h.session.deleteBoard.mock.mockImplementationOnce(async () => refused({ status: 502 }));
	await h.flow.deleteSent();
	assert.match(h.flow.view().message, /could not delete what you sent/u);
	assert.equal(h.flow.view().reviews.length, 1);
	h.flow.askAgain("delete");
	await h.flow.deleteSent();
	assert.deepEqual(h.session.deleteBoard.mock.calls[1]?.arguments, [BOARD]);
	assert.deepEqual(h.flow.view().reviews, []);
	assert.match(h.flow.view().message, /is deleted/u);
});

await test("a copy that was stored without a review can still be deleted", async () => {
	const h = setup();
	await ready(h, [autumn], BOARD);
	h.session.requestReview.mock.mockImplementationOnce(async () => refused({ status: 503 }));
	await h.flow.submit();
	assert.deepEqual(h.flow.view().reviews, []);
	assert.equal(h.flow.view().deletion, "offered");
});

await test("a board that another person started fresh gets nothing under its old key", async () => {
	const h = setup();
	h.stored.set(`autumn ${BOARD}`, [written]);
	h.stored.set(`autumn ${OTHER_BOARD}`, [{ ...written, reviewId: "r-2" }]);
	await ready(h, [autumn], BOARD);
	h.claimBoard.mock.mockImplementationOnce(async () => OTHER_BOARD);
	await h.flow.submit();
	await setImmediate();
	assert.equal(h.session.submitBoard.mock.callCount(), 0);
	const view = h.flow.view();
	assert.match(view.message, /we sent nothing/u);
	assert.deepEqual(
		view.reviews.map(({ reviewId }) => reviewId),
		["r-2"],
	);
});

await test("a copied file shows and asks for nothing of the original, and starts with a new key", async () => {
	const h = setup();
	h.stored.set(`autumn ${BOARD}`, [written]);
	h.claimBoard.mock.mockImplementation(async () => OTHER_BOARD);
	h.flow.setBoard({ copyOf: "Riverside Loop" });
	h.flow.setWorkspaces([autumn]);
	await setImmediate();
	h.flow.setPreview(preview);
	const asked = h.flow.view();
	assert.match(asked.copyOf ?? "", /Riverside Loop/u);
	assert.deepEqual([asked.reviews, asked.canSubmit, asked.form], [[], false, false]);
	await h.flow.submit();
	assert.equal(h.claimBoard.mock.callCount(), 0);
	assert.equal(h.session.submitBoard.mock.callCount(), 0);
	assert.equal(h.reads(), 0);

	h.flow.answerBoard("fresh");
	assert.deepEqual(h.markBoard.mock.calls[0]?.arguments, ["fresh", "Riverside Loop"]);
	h.flow.setBoard({ copyOf: "Riverside Loop" });
	assert.match(h.flow.view().message, /did not let Hephaestus mark this board/u);
	h.flow.answerBoard("fresh");
	h.flow.setBoard({ key: OTHER_BOARD });
	await setImmediate();
	const view = h.flow.view();
	assert.deepEqual([view.copyOf, view.message, view.reviews, view.form], [undefined, "", [], true]);
	await h.flow.submit();
	assert.deepEqual(
		h.bodies().map(({ sourceKey }) => sourceKey),
		[OTHER_BOARD],
	);
	assert.ok(h.session.listReviews.mock.calls.every((call) => call.arguments[1] === OTHER_BOARD));
});

await test("a member starts a board fresh only after a second step", async () => {
	const h = setup();
	h.stored.set(`autumn ${BOARD}`, [written]);
	await ready(h);
	assert.equal(h.flow.view().fresh, "none");
	h.flow.setBoard({ key: BOARD });
	await setImmediate();
	assert.equal(h.flow.view().fresh, "offered");
	h.flow.answerBoard("fresh");
	h.flow.askAgain("delete");
	h.flow.answerBoard("fresh");
	assert.equal(h.markBoard.mock.callCount(), 0);
	h.flow.askAgain("fresh");
	assert.deepEqual([h.flow.view().fresh, h.flow.view().deletion], ["asked", "offered"]);
	h.flow.answerBoard("fresh");
	assert.deepEqual(h.markBoard.mock.calls[0]?.arguments, ["fresh", BOARD]);
	h.flow.setBoard({ key: OTHER_BOARD });
	assert.deepEqual(h.flow.view().reviews, []);
});

await test("the panel reads every 5 seconds for 2 minutes, then every 30, and ends after 30 minutes", async () => {
	const h = setup();
	h.stored.set(`autumn ${BOARD}`, [running]);
	await ready(h, [autumn], BOARD);
	assert.equal(h.reads(), 1);
	const delays: number[] = [];
	while (h.sleepers.length > 0) {
		delays.push(await h.tick());
	}
	assert.deepEqual(
		delays.slice(0, 24),
		Array.from({ length: 24 }, () => 5000),
	);
	assert.ok(delays.slice(24).every((delay) => delay === 30_000));
	assert.equal(
		delays.reduce((sum, delay) => sum + delay, 0),
		30 * 60_000,
	);
	assert.equal(h.reads(), delays.length + 1);
	// An unchanged review is not read in full again.
	assert.equal(h.session.readReview.mock.callCount(), 1);
	assert.equal(h.flow.view().checkAgain, true);
	await h.flow.checkAgain();
	assert.equal(h.flow.view().checkAgain, false);
	assert.equal(h.sleepers.length, 1);
});

await test("the reading ends once the newest review has closed, and shows what came", async () => {
	const h = setup();
	h.stored.set(`autumn ${BOARD}`, [running]);
	await ready(h, [autumn], BOARD);
	h.stored.set(`autumn ${BOARD}`, [written]);
	await h.tick();
	assert.equal(h.sleepers.length, 0);
	const view = h.flow.view();
	assert.equal(view.announcement, "Review complete");
	assert.deepEqual(texts(view.reviews[0]?.lines), ["Join the two flows."]);
	assert.equal(view.checkAgain, false);
});

await test("feedback that is gone at the next read leaves the panel", async () => {
	const h = setup();
	h.stored.set(`autumn ${BOARD}`, [{ ...running, reviewId: "r-2" }, written]);
	await ready(h, [autumn], BOARD);
	await h.flow.showReview("r-1", true);
	assert.equal(h.flow.view().reviews[1]?.lines.length, 1);
	h.stored.set(`autumn ${BOARD}`, [{ ...running, reviewId: "r-2" }]);
	await h.tick();
	assert.equal(h.flow.view().reviews.length, 1);
});

await test("a failed read keeps what the panel shows, and a limit delays the next one", async () => {
	const h = setup();
	h.stored.set(`autumn ${BOARD}`, [running]);
	await ready(h, [autumn], BOARD);
	h.session.listReviews.mock.mockImplementationOnce(async () => refused({ status: 502 }));
	await h.tick();
	assert.match(h.flow.view().message, /could not read the feedback on this board/u);
	assert.equal(h.flow.view().reviews.length, 1);
	h.session.listReviews.mock.mockImplementationOnce(async () =>
		refused({ status: 429, retryAfterMs: 61_000 }),
	);
	assert.equal(await h.tick(), 5000);
	assert.match(h.flow.view().message, /Try again in 61 seconds/u);
	assert.equal(await h.tick(), 61_000);
	assert.equal(h.flow.view().message, "");
});

await test("the reading stops on sign-out, and nothing of the board stays", async () => {
	const h = setup();
	h.stored.set(`autumn ${BOARD}`, [running]);
	await ready(h, [autumn], BOARD);
	h.flow.setWorkspaces(undefined);
	await setImmediate();
	assert.equal(h.sleepers.length, 0);
	assert.equal(h.flow.view().visible, false);
	assert.deepEqual(h.flow.view().reviews, []);
});

await test("badge tones use the host codes and keep the server's words for unknown codes", () => {
	const badges = textElements(
		[
			{ tag: "span", kind: "outcome", code: "MET", text: "Erfüllt" },
			{ tag: "span", kind: "outcome", code: "PARTLY_MET", text: "Teilweise" },
			{ tag: "span", kind: "outcome", code: "FUTURE", text: "Met" },
			{ tag: "span", kind: "severity", code: "MINOR", text: "Hinweis" },
			{ tag: "span", kind: "severity", code: "MET", text: "Other" },
		],
		(_tag, tone) => ({ tone, textContent: "" }),
	);
	assert.deepEqual(badges, [
		{ tone: "success", textContent: "Erfüllt" },
		{ tone: "warning", textContent: "Teilweise" },
		{ tone: "secondary", textContent: "Met" },
		{ tone: "warning", textContent: "Hinweis" },
		{ tone: "secondary", textContent: "Other" },
	]);
});

await test("server text that holds HTML reaches the panel only as text", async () => {
	const h = setup();
	const html = '<img src=x onerror="alert(1)">';
	h.stored.set(`autumn ${BOARD}`, [{ ...running, closed: true, statusText: html }]);
	await ready(h, [autumn], BOARD);
	const lines = h.flow.view().reviews[0]?.lines ?? [];
	const elements = textElements(lines, (tag) => ({ tag, textContent: null as string | null }));
	assert.equal(elements[0]?.textContent, html);
	assert.deepEqual(new Set(Object.keys(elements[0])), new Set(["tag", "textContent"]));
});

await test("a request key is a version 4 UUID from Web Crypto's random bytes", () => {
	const key = newRequestKey({
		getRandomValues: globalThis.crypto.getRandomValues.bind(globalThis.crypto),
	});
	assert.match(key, /^[\da-f]{8}-[\da-f]{4}-4[\da-f]{3}-[89ab][\da-f]{3}-[\da-f]{12}$/u);
	const ones = newRequestKey({
		getRandomValues: <T extends ArrayBufferView>(bytes: T) => {
			new Uint8Array(bytes.buffer).fill(0xff);
			return bytes;
		},
	});
	assert.equal(ones, "ffffffff-ffff-4fff-bfff-ffffffffffff");
	assert.notEqual(newRequestKey(globalThis.crypto), key);
});
