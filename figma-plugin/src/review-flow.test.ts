import assert from "node:assert/strict";
import { mock, test } from "node:test";
import { setImmediate } from "node:timers/promises";

import type {
	HostReview,
	HostSourceReview,
	HostSubmitRequest,
	HostSubmittedVersion,
	HostTeam,
	HostTeamDetail,
	HostTeamItem,
} from "./api/types.gen.ts";
import type { SelectionDocument } from "./capture.ts";
import type { Answer, Problem } from "./host-session.ts";
import { isolated } from "./isolated.ts";
import { createReviewFlow, NEW_WORK, newRequestKey, type ReviewedNode } from "./review-flow.ts";
import { textElements } from "./review-view.ts";

const team: HostTeam = {
	teamId: "team-1",
	teamName: "Studio",
	workspaceSlug: "autumn",
	workspaceName: "Design",
};
const other: HostTeam = {
	teamId: "team-2",
	teamName: "Workshop",
	workspaceSlug: "winter",
	workspaceName: "Design",
};
const board: HostTeamItem = {
	itemId: 7,
	kind: "team.board",
	title: "Retro board",
	newestSequence: 3,
	newestVersionId: "v-3",
	newestSubmittedAt: "2026-12-10T12:00:00Z",
};
const untitled: HostTeamItem = { ...board, itemId: 8, title: undefined, newestSequence: 1 };
const design: HostTeamItem = { ...board, itemId: 9, kind: "team.design" };
const latestReview = {
	reviewId: "r-9",
	versionId: "v-3",
	statusText: "Done",
	requestedAt: "2026-12-10T12:00:00Z",
	sequence: 3,
	evidenceAvailable: true,
};
const sentAt = new Date(board.newestSubmittedAt).toLocaleString(undefined, {
	dateStyle: "medium",
	timeStyle: "short",
});
const detail = (items: HostTeamItem[]): HostTeamDetail => ({ ...team, items });
const submitted = {
	created: true,
	expiresAt: "2027-03-01T00:00:00Z",
	itemId: 7,
	sequence: 4,
	submittedAt: "2026-12-10T12:00:00Z",
	versionId: "v-4",
};
const review: HostReview = {
	reviewId: "r-1",
	itemId: 7,
	sequence: 4,
	versionId: "v-4",
	statusText: "Review is running",
	closed: false,
	audienceText: "Only the current members of Studio can read this.",
	evidenceAvailable: true,
	observations: [],
};
const document: SelectionDocument = {
	normalizer: "figma-selection/1",
	elements: [{ id: "1:2", kind: "sticky", parent: null, text: "Idée 🙂 <b>bold</b>" }],
	limitations: [],
};
const preview = { document, extent: "WHOLE_PAGE", tooLarge: false } as const;

const ok = <T>(value: T): Answer<T> => ({ ok: true, value });
const refused = (problem: Problem): Answer<never> => ({ ok: false, problem });
const documented = (status: number, slug: string, reason = "The server's reason."): Problem => ({
	status,
	slug,
	detail: reason,
});

function setup() {
	let time = 0;
	let keys = 0;
	const sleepers: { delay: number; resolve: () => void }[] = [];
	const session = {
		getTeam: mock.fn(
			async (_team: unknown) =>
				ok(detail([board, untitled, design])) as Answer<HostTeamDetail> | undefined,
		),
		submitVersion: mock.fn(
			// Like Hephaestus for a new version: it returns the key that the submission carried.
			async (_team: unknown, body: HostSubmitRequest, _cancel?: AbortSignal) =>
				ok({
					...submitted,
					...(body.sourceKey === undefined ? {} : { sourceKey: body.sourceKey }),
				}) as Answer<HostSubmittedVersion> | undefined,
		),
		requestReview: mock.fn(
			async (_team: unknown, _versionId: string) =>
				ok({ reviewId: "r-1" }) as Answer<{ reviewId: string }> | undefined,
		),
		readReview: mock.fn(
			async (_team: unknown, _reviewId: string) => ok(review) as Answer<HostReview> | undefined,
		),
		findSourceReview: mock.fn(
			async (_team: Pick<HostTeam, "teamId" | "workspaceSlug">, _source: string) =>
				ok({}) as Answer<HostSourceReview> | undefined,
		),
	};
	const reloadTeams = mock.fn();
	const reviewed = mock.fn((_report: ReviewedNode) => {
		/* The tests read what it was given. */
	});
	const flow = createReviewFlow({
		session,
		render() {
			/* The tests read the view. */
		},
		reviewed,
		reloadTeams,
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
		reloadTeams,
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
		advance(delay: number) {
			time += delay;
		},
		submitted: () => session.submitVersion.mock.calls.map((call) => call.arguments[1]),
	};
}

type Harness = ReturnType<typeof setup>;

/** Connects with the teams and shows the preview. With one team, the member then saves the work as `saveAs`, unless false. */
async function ready(h: Harness, teams: HostTeam[] = [team], saveAs: string | false = NEW_WORK) {
	h.flow.setTeams(teams);
	if (teams.length === 1) {
		await setImmediate();
		if (saveAs !== false) {
			h.flow.chooseTarget(saveAs);
		}
	}
	h.flow.setPreview(preview);
}

/** Chooses the team, and then saves the work as `saveAs`, unless false. */
async function choose(h: Harness, which: HostTeam, saveAs: string | false = NEW_WORK) {
	const value = h.flow
		.view()
		.teams.find(({ label }) => label.startsWith(isolated(which.teamName)))?.value;
	if (value === undefined) {
		assert.fail(`No choice for ${which.teamName}.`);
	}
	h.flow.chooseTeam(value);
	await setImmediate();
	if (saveAs !== false) {
		h.flow.chooseTarget(saveAs);
	}
}

const decode = (body: HostSubmitRequest) => Buffer.from(body.document, "base64").toString("utf8");

await test("one team is selected, several are never guessed, and a file never picks a team", async () => {
	const h = setup();
	await ready(h, [team, other]);
	let view = h.flow.view();
	assert.equal(view.team, "");
	assert.deepEqual(
		view.teams.map(({ label }) => label),
		[
			"Choose a team",
			`${isolated("Studio")} (${isolated("Design")})`,
			`${isolated("Workshop")} (${isolated("Design")})`,
		],
	);
	assert.equal(view.canSubmit, false);
	await h.flow.submit();
	assert.equal(h.session.submitVersion.mock.callCount(), 0);
	assert.equal(h.session.getTeam.mock.callCount(), 0);
	await choose(h, other);
	view = h.flow.view();
	assert.equal(view.canSubmit, true);
	assert.equal(
		view.destination,
		`Get feedback sends this preview to ${isolated("Workshop")}. Only current members of the team can see it.`,
	);

	const single = setup();
	await ready(single);
	assert.notEqual(single.flow.view().team, "");
	assert.equal(single.flow.view().canSubmit, true);
});

await test("the member chooses where the work goes, and an item is never chosen for them", async () => {
	const h = setup();
	await ready(h, [team], false);
	let view = h.flow.view();
	assert.equal(view.target, "");
	assert.deepEqual(
		view.targets.map(({ label }) => label),
		[
			"Choose where the work goes",
			"New work",
			`New version of ${isolated("Retro board")} (version 3, ${sentAt})`,
			`New version of Untitled work (version 1, ${sentAt})`,
		],
	);
	assert.equal(view.canSubmit, false);
	assert.match(view.destination, / Choose where the work goes first\.$/u);
	await h.flow.submit();
	assert.equal(h.session.submitVersion.mock.callCount(), 0);
	h.flow.chooseTarget("new");
	view = h.flow.view();
	assert.equal(view.canSubmit, true);
	assert.equal(view.targets[0]?.label, "New work");
	await h.flow.submit();
	assert.equal(h.submitted()[0]?.itemId, undefined);
	h.flow.chooseTarget("8");
	await h.flow.submit();
	assert.equal(h.submitted()[1]?.itemId, 8);
});

await test("a team without earlier work starts at New work, and each team change asks again", async () => {
	const h = setup();
	h.session.getTeam.mock.mockImplementation(async (chosen) =>
		ok(detail(chosen === other ? [design] : [board])),
	);
	await ready(h, [team, other]);
	await choose(h, other, false);
	let view = h.flow.view();
	assert.equal(view.target, "new");
	assert.deepEqual(
		view.targets.map(({ label }) => label),
		["New work"],
	);
	assert.equal(view.canSubmit, true);
	await choose(h, team, false);
	assert.equal(h.flow.view().target, "");
	h.flow.chooseTarget("7");
	await choose(h, other, false);
	await choose(h, team, false);
	view = h.flow.view();
	assert.equal(view.target, "");
	assert.equal(view.canSubmit, false);
});

await test("the submission is exactly the previewed document, then its review is requested", async () => {
	const h = setup();
	await ready(h);
	await h.flow.submit();
	const [body] = h.submitted();
	assert.ok(body);
	assert.equal(body.kind, "team.board");
	assert.equal(body.normalizer, "figma-selection/1");
	assert.equal(decode(body), JSON.stringify(document));
	assert.deepEqual(
		new Set(Object.keys(body)),
		new Set(["document", "extent", "kind", "normalizer", "requestKey"]),
	);
	assert.deepEqual(h.session.requestReview.mock.calls[0]?.arguments, [team, "v-4"]);
	assert.deepEqual(h.session.readReview.mock.calls[0]?.arguments, [team, "r-1"]);
	assert.deepEqual(h.session.submitVersion.mock.calls[0]?.arguments[0], team);
});

await test("a too large or missing preview cannot be sent", async () => {
	const h = setup();
	await ready(h);
	h.flow.setPreview({ ...preview, tooLarge: true });
	assert.equal(h.flow.view().canSubmit, false);
	h.flow.setPreview(undefined);
	assert.equal(h.flow.view().canSubmit, false);
	await h.flow.submit();
	assert.equal(h.session.submitVersion.mock.callCount(), 0);
});

await test("a lost reply retries with the same request key, and any change makes a new one", async () => {
	const h = setup();
	await ready(h, [team, other]);
	await choose(h, team);
	h.session.submitVersion.mock.mockImplementationOnce(async () => {
		throw new Error("The reply was lost.");
	});
	await h.flow.submit();
	assert.match(h.flow.view().message, /could not reach Hephaestus/u);
	await h.flow.submit();
	const keys = h.submitted().map((body) => body.requestKey);
	assert.equal(keys[0], keys[1]);
	// After a success the next intended submission is a new one.
	await h.flow.submit();
	assert.notEqual(h.submitted()[2]?.requestKey, keys[1]);

	const failing = () =>
		h.session.submitVersion.mock.mockImplementationOnce(async () =>
			refused(documented(409, "submission-busy")),
		);
	failing();
	await h.flow.submit();
	const kept = h.submitted().at(-1)?.requestKey;
	h.flow.setPreview({ ...preview, document: { ...document, elements: [] } });
	failing();
	await h.flow.submit();
	assert.notEqual(h.submitted().at(-1)?.requestKey, kept);
	const afterDocument = h.submitted().at(-1)?.requestKey;
	h.flow.chooseTarget("8");
	failing();
	await h.flow.submit();
	assert.notEqual(h.submitted().at(-1)?.requestKey, afterDocument);
	const afterTarget = h.submitted().at(-1)?.requestKey;
	await choose(h, other);
	failing();
	await h.flow.submit();
	assert.notEqual(h.submitted().at(-1)?.requestKey, afterTarget);
});

await test("a submission says how much of the page its own preview holds, and another answer is a new request", async () => {
	const h = setup();
	await ready(h);
	h.session.submitVersion.mock.mockImplementationOnce(async () => {
		throw new Error("The reply was lost.");
	});
	await h.flow.submit();
	// A note was added beside the selection: the same document is now a part of the page.
	h.flow.setPreview({ ...preview, extent: "PART_OF_PAGE" });
	await h.flow.submit();
	const [whole, part] = h.submitted();
	assert.deepEqual([whole?.extent, part?.extent], ["WHOLE_PAGE", "PART_OF_PAGE"]);
	assert.equal(whole?.document, part?.document);
	assert.notEqual(whole?.requestKey, part?.requestKey);
});

await test("a refused request key starts the next attempt with a new key", async () => {
	const h = setup();
	await ready(h);
	h.session.submitVersion.mock.mockImplementationOnce(async () =>
		refused(documented(409, "request-key-reused")),
	);
	await h.flow.submit();
	assert.match(h.flow.view().message, /different work/u);
	await h.flow.submit();
	assert.notEqual(h.submitted()[0]?.requestKey, h.submitted()[1]?.requestKey);
});

await test("a stored version whose review is refused offers Try again for the review only", async () => {
	const h = setup();
	await ready(h);
	h.session.requestReview.mock.mockImplementationOnce(async () =>
		refused({ status: 422, detail: "The setup was withdrawn." }),
	);
	await h.flow.submit();
	let view = h.flow.view();
	assert.match(view.message, /stored as version 4/u);
	assert.match(view.message, /The setup was withdrawn\./u);
	assert.equal(view.retry, true);
	await h.flow.retry();
	assert.equal(h.session.submitVersion.mock.callCount(), 1);
	assert.equal(h.session.requestReview.mock.callCount(), 2);
	assert.deepEqual(h.session.requestReview.mock.calls[1]?.arguments, [team, "v-4"]);
	view = h.flow.view();
	assert.equal(view.retry, false);
	assert.equal(h.session.readReview.mock.callCount(), 1);
});

await test("a refusal without the documented shape gets a general sentence, never raw text", async () => {
	const h = setup();
	await ready(h);
	h.session.requestReview.mock.mockImplementationOnce(async () => refused({ status: 502 }));
	await h.flow.submit();
	assert.match(h.flow.view().message, /did not start the review/u);
	assert.equal(h.flow.view().retry, true);
});

await test("a spent budget shows whom to ask, not a time to wait", async () => {
	const h = setup();
	await ready(h);
	h.session.requestReview.mock.mockImplementationOnce(async () =>
		refused({ status: 429, detail: "The monthly budget is spent. Ask whoever manages the team." }),
	);
	await h.flow.submit();
	assert.match(
		h.flow.view().message,
		/The monthly budget is spent\. Ask whoever manages the team\./u,
	);
	h.session.requestReview.mock.mockImplementationOnce(async () =>
		refused({ status: 429, detail: "Too many requests.", retryAfterMs: 3_500_000 }),
	);
	await h.flow.retry();
	assert.match(h.flow.view().message, /Try again in 59 minutes\./u);
});

await test("a submission holds the choices, and its answer is dropped after a sign-out", async () => {
	const h = setup();
	await ready(h, [team, other]);
	await choose(h, team);
	let finish: ((answer: Answer<typeof submitted>) => void) | undefined;
	h.session.submitVersion.mock.mockImplementationOnce(
		async () =>
			// oxlint-disable-next-line promise/avoid-new -- Hold the answer while the member changes the team.
			new Promise((resolve) => {
				finish = resolve;
			}),
	);
	const pending = h.flow.submit();
	await setImmediate();
	const chosen = h.flow.view();
	assert.equal(chosen.locked, true);
	await choose(h, other);
	h.flow.chooseTarget("7");
	assert.equal(h.flow.view().team, chosen.team);
	assert.equal(h.flow.view().target, "new");
	h.flow.setTeams(undefined);
	finish?.(ok(submitted));
	await pending;
	assert.equal(h.session.requestReview.mock.callCount(), 0);
	assert.equal(h.flow.view().message, "");
	assert.deepEqual(h.flow.view().result, []);
	assert.equal(h.flow.view().locked, false);
});

await test("a change of the preview cancels a submission that is not sent yet", async () => {
	const h = setup();
	await ready(h);
	h.session.submitVersion.mock.mockImplementationOnce(async (_team, _body, cancel) => {
		assert.equal(cancel?.aborted, false);
		h.flow.setPreview(undefined);
		assert.equal(cancel.aborted, true);
		return refused({ status: 0, slug: "not-sent" });
	});
	await h.flow.submit();
	assert.match(h.flow.view().message, /changed before we sent it, so we sent nothing/u);
	assert.equal(h.session.requestReview.mock.callCount(), 0);
});

await test("the next submission after new work is a new version of it, also if the items are not read again", async () => {
	const h = setup();
	await ready(h);
	h.session.submitVersion.mock.mockImplementation(async () =>
		ok({ ...submitted, itemId: 41, sequence: 1, versionId: "v-41" }),
	);
	h.session.getTeam.mock.mockImplementation(async () => refused({ status: 502 }));
	await h.flow.submit();
	await setImmediate();
	const view = h.flow.view();
	assert.equal(view.target, "41");
	assert.match(
		view.targets.find(({ value }) => value === "41")?.label ?? "",
		/^New version of Untitled work \(version 1, /u,
	);
	assert.equal(view.canSubmit, true);
	assert.equal(view.result.length > 0, true);

	await h.flow.submit();
	await h.flow.submit();
	h.flow.chooseTarget("new");
	await h.flow.submit();
	assert.deepEqual(
		h.submitted().map(({ itemId }) => itemId),
		[undefined, 41, 41, undefined],
	);
	// Each success ends its request key, also when the next submission has the same document and target.
	assert.equal(new Set(h.submitted().map(({ requestKey }) => requestKey)).size, 4);
});

await test("work waits until the member can see the items, and after a failed read", async () => {
	const h = setup();
	h.session.getTeam.mock.mockImplementationOnce(async () => refused({ status: 502 }));
	h.flow.setTeams([team]);
	h.flow.setPreview(preview);
	assert.equal(h.flow.view().canSubmit, false);
	await setImmediate();
	assert.match(h.flow.view().message, /could not read the work/u);
	assert.equal(h.flow.view().canSubmit, true);
	assert.equal(h.flow.view().retry, true);
	await h.flow.retry();
	assert.equal(h.flow.view().target, "");
	assert.equal(h.flow.view().targets.length, 4);
	assert.equal(h.flow.view().message, "");

	const refusedToo = setup();
	refusedToo.session.getTeam.mock.mockImplementationOnce(async () => refused({ status: 502 }));
	await ready(refusedToo);
	refusedToo.session.submitVersion.mock.mockImplementationOnce(async () =>
		refused({ status: 502 }),
	);
	await refusedToo.flow.submit();
	await setImmediate();
	assert.equal(refusedToo.flow.view().targets.length, 3);
	assert.match(refusedToo.flow.view().message, /could not store this preview/u);
});

await test("a team that is gone is never replaced, and its message stays", async () => {
	for (const left of [[other], [], [other, { ...other, teamId: "team-3" }]]) {
		const h = setup();
		await ready(h, [team, other]);
		await choose(h, team);
		h.session.requestReview.mock.mockImplementationOnce(async () =>
			refused(documented(404, "unknown-team")),
		);
		await h.flow.submit();
		assert.equal(h.reloadTeams.mock.callCount(), 1);
		const text = `Your work is stored as version 4. Hephaestus no longer lists ${isolated("Studio")} for you.`;
		assert.equal(h.flow.view().message, text);
		h.flow.setTeams(left);
		await setImmediate();
		assert.equal(h.flow.view().message, text);
		assert.equal(h.flow.view().team, "");
		assert.equal(h.flow.view().canSubmit, false);
		await h.flow.submit();
		assert.equal(h.session.submitVersion.mock.callCount(), 1);
	}
});

await test("an item that is gone leaves the choice to the member", async () => {
	const h = setup();
	await ready(h);
	h.flow.chooseTarget("8");
	h.session.submitVersion.mock.mockImplementationOnce(async () => ok({ ...submitted, itemId: 8 }));
	h.session.getTeam.mock.mockImplementationOnce(async () => ok(detail([board])));
	// The quiet read after a submission finds the item gone.
	await h.flow.submit();
	await setImmediate();
	assert.equal(h.flow.view().target, "");
	assert.equal(h.flow.view().canSubmit, false);
	h.flow.chooseTarget("new");
	assert.equal(h.flow.view().canSubmit, true);
});

await test("a direction mark in a title or a name cannot reorder the words that the panel puts around it", async () => {
	const mark = "\u202E";
	const named: HostTeam = { ...team, teamName: `Studio${mark}`, workspaceName: `Design${mark}` };
	const title = `Retro board${mark}`;
	const h = setup();
	h.session.getTeam.mock.mockImplementation(async () =>
		ok(detail([{ ...board, title }, untitled])),
	);
	await ready(h, [named]);
	const view = h.flow.view();
	assert.deepEqual(
		view.teams.map(({ label }) => label),
		[`${isolated(named.teamName)} (${isolated(named.workspaceName)})`],
	);
	assert.equal(
		view.destination,
		`Get feedback sends this preview to ${isolated(named.teamName)}. Only current members of the team can see it.`,
	);
	assert.deepEqual(
		view.targets.map(({ label }) => label),
		[
			"New work",
			`New version of ${isolated(title)} (version 3, ${sentAt})`,
			`New version of Untitled work (version 1, ${sentAt})`,
		],
	);
	h.flow.chooseTarget("7");
	await h.flow.submit();
	assert.equal(h.flow.view().result[0]?.text, `Review of ${isolated(title)}, version 4`);
	h.flow.chooseTarget("new");
	h.session.submitVersion.mock.mockImplementationOnce(async () =>
		refused(documented(404, "unknown-team")),
	);
	await h.flow.submit();
	assert.equal(
		h.flow.view().message,
		`Hephaestus no longer lists ${isolated(named.teamName)} for you.`,
	);
});

await test("the review of one item never stands under the choice of another", async () => {
	const h = setup();
	await ready(h);
	h.flow.chooseTarget("7");
	await h.flow.submit();
	assert.equal(h.flow.view().result[0]?.text, `Review of ${isolated("Retro board")}, version 4`);
	assert.equal(h.flow.view().announcement, "Review is running");
	h.flow.chooseTarget("8");
	assert.deepEqual(h.flow.view().result, []);
	assert.equal(h.flow.view().announcement, "");
	assert.equal(h.sleepers.length, 0);
});

await test("Check again keeps the review until the next answer", async () => {
	const h = setup();
	await ready(h);
	await h.flow.submit();
	const before = h.flow.view().result;
	h.session.readReview.mock.mockImplementationOnce(async () => refused({ status: 502 }));
	await h.flow.checkAgain();
	assert.deepEqual(h.flow.view().result, before);
	h.session.readReview.mock.mockImplementationOnce(async () => refused({ status: 404 }));
	await h.flow.checkAgain();
	assert.deepEqual(h.flow.view().result, []);
	assert.match(h.flow.view().message, /no longer available here/u);
});

await test("back to selection stops polling and keeps the selected team and work", async () => {
	const h = setup();
	await ready(h);
	await h.flow.submit();
	const { team: chosen, target } = h.flow.view();
	h.flow.back();
	assert.deepEqual(h.flow.view().result, []);
	assert.equal(h.flow.view().checkAgain, false);
	assert.equal(h.flow.view().team, chosen);
	assert.equal(h.flow.view().target, target);
	assert.equal(h.flow.view().canSubmit, true);
	assert.equal(h.sleepers.length, 0);
});

await test("show in file selects a cited table once and ignores other versions and expired citations", async () => {
	const h = setup();
	await ready(h);
	h.flow.setPreview({
		...preview,
		document: {
			...document,
			elements: [
				...document.elements,
				{
					id: "1:3",
					kind: "table",
					parent: null,
					rows: 1,
					columns: 1,
					headerRow: false,
					headerColumn: false,
				},
				{ id: "1:3/0/0", kind: "cell", parent: "1:3", row: 0, column: 0, text: "Ride" },
			],
		},
	});
	const citation = { versionId: "v-4", snapshotId: "s-1", elementId: "1:3/0/0" };
	const observation = {
		observationId: "o-1",
		practiceName: "Connections",
		outcome: "MET",
		outcomeText: "Met",
		recordedAt: submitted.submittedAt,
		problems: [],
		citations: [citation, citation],
	};
	h.session.readReview.mock.mockImplementation(async () =>
		ok({
			...review,
			observations: [
				observation,
				{
					...observation,
					observationId: "o-2",
					citations: [
						{ ...citation, versionId: "v-3" },
						{ elementId: "1:2", versionId: "v-4" },
					],
				},
			],
		}),
	);
	await h.flow.submit();
	assert.deepEqual(
		h.flow.view().result.filter(({ tag }) => tag === "button"),
		[{ tag: "button", text: "Show in file", nodes: ["1:3"] }],
	);
});

const RUNNING =
	"Hephaestus is still reviewing this version. Its observations appear here once it records them.";

await test("the result shows the server's texts and says when there is nothing to show", async () => {
	const h = setup();
	h.session.readReview.mock.mockImplementation(async () =>
		ok({ ...review, observationsText: RUNNING }),
	);
	await ready(h);
	await h.flow.submit();
	let lines = h.flow.view().result.map(({ text }) => text);
	assert.deepEqual(lines, [
		`Review of ${isolated("Retro board")}, version 4`,
		"Review is running",
		"Only the current members of Studio can read this.",
		RUNNING,
	]);
	assert.ok(!lines.some((line) => /no problems/iu.test(line)));

	h.session.readReview.mock.mockImplementation(async () =>
		ok({
			...review,
			observations: [
				{
					observationId: "o-1",
					practiceName: "Check your work",
					outcome: "NOT_MET",
					outcomeText: "Not met",
					recordedAt: "2026-12-10T12:00:00Z",
					summary: "Name the goal.",
					notReadText: "Hidden layers were not read.",
					problems: [
						{ problemId: "p-1", severity: "MAJOR", severityText: "Important", summary: "No goal." },
						{ problemId: "p-2", severity: "MINOR", severityText: "Minor" },
					],
					citations: [
						{ elementId: "1:2", versionId: "v-4", snapshotId: "s-1", label: "Sticky note: Idée" },
						{ elementId: "1:3", versionId: "v-4", snapshotId: "s-1" },
						{ elementId: "1:4", versionId: "v-4", label: "Old text must stay hidden" },
					],
				},
			],
		}),
	);
	await h.flow.checkAgain();
	lines = h.flow.view().result.map(({ text }) => text);
	assert.deepEqual(
		h.flow
			.view()
			.result.slice(3, 15)
			.map(({ tag }) => tag),
		["h3", "span", "p", "p", "h4", "small", "small", "small", "button", "span", "aside", "span"],
	);
	assert.deepEqual(
		h.flow.view().result.filter(({ tag }) => tag === "span"),
		[
			{ tag: "span", kind: "outcome", code: "NOT_MET", text: "Not met" },
			{ tag: "span", kind: "severity", code: "MAJOR", text: "Important" },
			{ tag: "span", kind: "severity", code: "MINOR", text: "Minor" },
		],
	);
	assert.deepEqual(lines.slice(3), [
		"Check your work",
		"Not met",
		"Name the goal.",
		"Hidden layers were not read.",
		"Cited in the work",
		"Sticky note: Idée",
		"An unnamed element",
		"No longer available",
		"Show in file",
		"Important",
		"No goal.",
		"Minor",
		"This panel shows the newest observations. The review page of your team in Hephaestus shows all of them.",
	]);
	// A new selection cannot make an unrelated id from the review navigable.
	h.flow.setPreview(undefined);
	assert.deepEqual(
		h.flow.view().result.find(({ tag }) => tag === "button"),
		{
			tag: "button",
			text: "Show in file",
			nodes: ["1:2"],
		},
	);

	h.session.readReview.mock.mockImplementation(async () =>
		ok({
			...review,
			evidenceAvailable: false,
			evidenceText: "The work ended and its evidence is gone.",
		}),
	);
	await h.flow.checkAgain();
	lines = h.flow.view().result.map(({ text }) => text);
	assert.deepEqual(lines.slice(3), ["The work ended and its evidence is gone."]);
});

await test("a review without observations shows the server's reason for each status, and no claim of its own", async () => {
	// The server's texts for a review that is running, checked no practice, failed and was cancelled.
	const reasons = [
		RUNNING,
		"Hephaestus did not finish this review, or it held back what it found. That says nothing about your work.",
		"This review failed before it recorded an observation. That says nothing about your work.",
		"This review was cancelled before it recorded an observation. That says nothing about your work.",
	];
	for (const observationsText of reasons) {
		const h = setup();
		h.session.readReview.mock.mockImplementation(async () => ok({ ...review, observationsText }));
		await ready(h);
		await h.flow.submit();
		assert.deepEqual(
			h.flow
				.view()
				.result.slice(3)
				.map(({ text }) => text),
			[observationsText],
		);
	}

	// A server that sends no reason gets no sentence: the panel never says on its own that the review found nothing.
	const h = setup();
	await ready(h);
	await h.flow.submit();
	assert.deepEqual(h.flow.view().result.slice(3), []);
});

await test("badge tones use the host codes and keep the server's words for unknown codes", () => {
	const badges = textElements(
		[
			{ tag: "span", kind: "outcome", code: "MET", text: "Erfüllt" },
			{ tag: "span", kind: "outcome", code: "FUTURE", text: "Met" },
			{ tag: "span", kind: "severity", code: "MINOR", text: "Hinweis" },
			{ tag: "span", kind: "severity", code: "MET", text: "Other" },
		],
		(_tag, tone) => ({ tone, textContent: "" }),
	);
	assert.deepEqual(badges, [
		{ tone: "success", textContent: "Erfüllt" },
		{ tone: "secondary", textContent: "Met" },
		{ tone: "warning", textContent: "Hinweis" },
		{ tone: "secondary", textContent: "Other" },
	]);
});

await test("server text that holds HTML reaches the panel only as text", async () => {
	const h = setup();
	await ready(h);
	const html = '<img src=x onerror="alert(1)">';
	h.session.readReview.mock.mockImplementation(async () =>
		ok({ ...review, statusText: html, audienceText: `<b>${html}</b>` }),
	);
	await h.flow.submit();
	const { result } = h.flow.view();
	assert.equal(result[1]?.text, html);
	const elements = textElements(result, (tag) => ({ tag, textContent: null as string | null }));
	assert.equal(elements[1]?.textContent, html);
	assert.deepEqual(new Set(Object.keys(elements[1])), new Set(["tag", "textContent"]));
});

await test("polling reads every 5 seconds for 2 minutes, then every 30, and ends after 30 minutes", async () => {
	const h = setup();
	await ready(h);
	await h.flow.submit();
	assert.equal(h.session.readReview.mock.callCount(), 1);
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
	assert.equal(h.session.readReview.mock.callCount(), delays.length + 1);
	assert.equal(h.flow.view().checkAgain, true);
	assert.match(h.flow.view().message, /Check again/u);
	await h.flow.checkAgain();
	assert.equal(h.session.readReview.mock.callCount(), delays.length + 2);
	assert.equal(h.sleepers.length, 1);
	assert.equal(h.flow.view().message, "");
});

await test("polling ends once the review has closed, and Check again is no longer offered", async () => {
	const h = setup();
	await ready(h);
	await h.flow.submit();
	assert.equal(h.flow.view().checkAgain, true);
	h.session.readReview.mock.mockImplementationOnce(async () =>
		ok({ ...review, statusText: "Review complete", closed: true }),
	);
	await h.tick();
	assert.equal(h.session.readReview.mock.callCount(), 2);
	assert.equal(h.sleepers.length, 0);
	assert.equal(h.flow.view().checkAgain, false);
	assert.equal(h.flow.view().message, "");
	assert.equal(h.flow.view().announcement, "Review complete");
});

await test("a review that has already closed is read once", async () => {
	const h = setup();
	h.session.readReview.mock.mockImplementation(async () => ok({ ...review, closed: true }));
	await ready(h);
	await h.flow.submit();
	await setImmediate();
	assert.equal(h.session.readReview.mock.callCount(), 1);
	assert.equal(h.sleepers.length, 0);
	assert.equal(h.flow.view().checkAgain, false);
	assert.notEqual(h.flow.view().result.length, 0);
});

await test("polling stops on sign-out", async () => {
	const h = setup();
	await ready(h);
	await h.flow.submit();
	assert.equal(h.sleepers.length, 1);
	h.flow.setTeams(undefined);
	await setImmediate();
	assert.equal(h.sleepers.length, 0);
	assert.equal(h.session.readReview.mock.callCount(), 1);
	assert.equal(h.flow.view().visible, false);
	assert.deepEqual(h.flow.view().result, []);
});

await test("polling stops on a team change", async () => {
	const h = setup();
	await ready(h, [team, other]);
	await choose(h, team);
	await h.flow.submit();
	assert.equal(h.sleepers.length, 1);
	await choose(h, other);
	assert.equal(h.sleepers.length, 0);
	assert.equal(h.session.readReview.mock.callCount(), 1);
	assert.deepEqual(h.flow.view().result, []);
});

await test("polling follows only the review that is open", async () => {
	const h = setup();
	await ready(h);
	await h.flow.submit();
	h.session.requestReview.mock.mockImplementationOnce(async () => ok({ reviewId: "r-2" }));
	await h.flow.submit();
	assert.equal(h.sleepers.length, 1);
	await h.tick();
	await h.tick();
	const read = h.session.readReview.mock.calls.map((call) => call.arguments[1]);
	assert.deepEqual(read, ["r-1", "r-2", "r-2", "r-2"]);
});

await test("a rate limit with Retry-After delays the next read", async () => {
	const h = setup();
	await ready(h);
	await h.flow.submit();
	h.session.readReview.mock.mockImplementationOnce(async () =>
		refused({ status: 429, retryAfterMs: 61_000 }),
	);
	assert.equal(await h.tick(), 5000);
	assert.match(h.flow.view().message, /Try again in 61 seconds/u);
	assert.equal(await h.tick(), 61_000);
	assert.equal(h.session.readReview.mock.callCount(), 3);
	assert.equal(h.flow.view().message, "");
});

await test("a refused submission because of a rate limit says when to try again", async () => {
	const h = setup();
	await ready(h);
	h.session.submitVersion.mock.mockImplementationOnce(async () =>
		refused({ status: 429, retryAfterMs: 12_000 }),
	);
	await h.flow.submit();
	assert.match(h.flow.view().message, /in 12 seconds/u);
	h.session.submitVersion.mock.mockImplementationOnce(async () => refused({ status: 429 }));
	await h.flow.submit();
	assert.match(h.flow.view().message, /in a little while/u);
});

for (const [slug, status, words] of [
	["retention-ended", 409, /keeps no new team work/u],
	["submission-busy", 409, /holds this team/u],
	["unsupported-kind", 422, /cannot read this kind/u],
	["document-refused", 422, /could not read this preview/u],
] as const) {
	await test(`a ${slug} refusal gets its own sentence`, async () => {
		const h = setup();
		await ready(h);
		h.session.submitVersion.mock.mockImplementationOnce(async () =>
			refused(documented(status, slug, "RAW <server> TEXT")),
		);
		await h.flow.submit();
		assert.match(h.flow.view().message, words);
		assert.ok(!h.flow.view().message.includes("RAW"));
		assert.equal(h.session.requestReview.mock.callCount(), 0);
	});
}

await test("an unknown team reads the teams again and an unknown item reads the items again", async () => {
	const h = setup();
	await ready(h);
	h.flow.chooseTarget("8");
	h.session.submitVersion.mock.mockImplementationOnce(async () =>
		refused(documented(404, "unknown-item")),
	);
	h.session.getTeam.mock.mockImplementationOnce(async () => ok(detail([board])));
	await h.flow.submit();
	await setImmediate();
	assert.match(h.flow.view().message, /no longer in this team/u);
	assert.equal(h.flow.view().target, "");
	assert.deepEqual(
		h.flow.view().targets.map(({ value }) => value),
		["", "new", "7"],
	);
	assert.equal(h.flow.view().canSubmit, false);
	h.flow.chooseTarget("new");
	h.session.submitVersion.mock.mockImplementationOnce(async () =>
		refused(documented(404, "unknown-team")),
	);
	await h.flow.submit();
	assert.equal(h.reloadTeams.mock.callCount(), 1);
	assert.match(
		h.flow.view().message,
		new RegExp(`no longer lists ${isolated("Studio")} for you`, "u"),
	);
});

await test("an item with a latest review offers it, so a reopened panel finds the result", async () => {
	const h = setup();
	h.session.getTeam.mock.mockImplementation(async () =>
		ok(
			detail([
				{
					...board,
					latestReview,
				},
				untitled,
			]),
		),
	);
	await ready(h);
	assert.equal(h.flow.view().latest, false);
	h.flow.chooseTarget("7");
	assert.equal(h.flow.view().latest, true);
	h.flow.chooseTarget("8");
	assert.equal(h.flow.view().latest, false);
	h.flow.chooseTarget("7");
	await h.flow.showLatest();
	await setImmediate();
	assert.deepEqual(h.session.readReview.mock.calls[0]?.arguments, [team, "r-9"]);
	assert.equal(h.session.submitVersion.mock.callCount(), 0);
});

await test("a created review names the node it was for, once, and a refused one names nothing", async () => {
	const h = setup();
	await ready(h);
	h.flow.setPreview({ ...preview, root: "1:9" });
	h.session.requestReview.mock.mockImplementationOnce(async () =>
		refused({ status: 422, detail: "The setup was withdrawn." }),
	);
	await h.flow.submit();
	assert.equal(h.reviewed.mock.callCount(), 0);
	await h.flow.retry();
	assert.deepEqual(
		h.reviewed.mock.calls.map((call) => call.arguments),
		[[{ node: "1:9", source: h.submitted()[0]?.sourceKey }]],
	);
});

await test("a preview that is not one section, frame or table names no node", async () => {
	const h = setup();
	await ready(h);
	await h.flow.submit();
	assert.equal(h.session.requestReview.mock.callCount(), 1);
	assert.equal(h.reviewed.mock.callCount(), 0);
});

await test("each submission of a node sends a new source key, and the node gets it once the review starts", async () => {
	const h = setup();
	await ready(h);
	h.flow.setPreview({ ...preview, root: "1:9" });
	await h.flow.submit();
	const first = h.submitted()[0]?.sourceKey;
	assert.ok(first !== undefined);
	assert.notEqual(first, h.submitted()[0]?.requestKey);
	// The member changes the work on the node and sends it again: the new key replaces the old one on the node.
	h.flow.setPreview({
		...preview,
		root: "1:9",
		document: {
			...document,
			elements: [{ id: "1:2", kind: "sticky", parent: null, text: "Changed" }],
		},
	});
	await h.flow.submit();
	const again = h.submitted()[1]?.sourceKey;
	assert.ok(again !== undefined);
	assert.notEqual(again, first);
	assert.deepEqual(
		h.reviewed.mock.calls.map((call) => call.arguments),
		[[{ node: "1:9", source: first }], [{ node: "1:9", source: again }]],
	);
});

const sourceKey = "0f6c2a4e-8b1d-4c3f-9e7a-5d2b1c0a9f88";

await test("the node keeps the key that Hephaestus returns, which is the existing version's for unchanged work", async () => {
	const h = setup();
	await ready(h);
	h.flow.setPreview({ ...preview, root: "1:9" });
	h.session.submitVersion.mock.mockImplementationOnce(async () =>
		ok({ ...submitted, created: false, sourceKey }),
	);
	await h.flow.submit();
	assert.notEqual(h.submitted()[0]?.sourceKey, sourceKey);
	assert.deepEqual(
		h.reviewed.mock.calls.map((call) => call.arguments),
		[[{ node: "1:9", source: sourceKey }]],
	);
});

await test("a version without a key gives the node no key and no button", async () => {
	const h = setup();
	await ready(h);
	h.flow.setPreview({ ...preview, root: "1:9" });
	h.session.submitVersion.mock.mockImplementationOnce(async () =>
		ok({ ...submitted, created: false }),
	);
	await h.flow.submit();
	assert.equal(h.session.requestReview.mock.callCount(), 1);
	assert.equal(h.reviewed.mock.callCount(), 0);
});

const found = {
	itemId: 7,
	reviewId: "r-5",
	requestedAt: "2026-12-11T09:00:00Z",
};

await test("the file's button asks the member's teams in turn once connected, and opens the first review found", async () => {
	const h = setup();
	h.session.findSourceReview.mock.mockImplementation(async (asked) =>
		ok(asked.teamId === other.teamId ? { latest: found } : {}),
	);
	h.flow.showFeedback(sourceKey);
	await setImmediate();
	assert.equal(h.session.findSourceReview.mock.callCount(), 0);
	h.flow.setTeams([team, other]);
	for (let turn = 0; turn < 4; turn += 1) {
		await setImmediate();
	}
	assert.deepEqual(
		h.session.findSourceReview.mock.calls.map((call) => call.arguments),
		[
			[team, sourceKey],
			[other, sourceKey],
		],
	);
	assert.equal(
		h.flow.view().team,
		h.flow.view().teams.find(({ label }) => label.startsWith(isolated("Workshop")))?.value,
	);
	assert.equal(h.flow.view().target, "7");
	assert.deepEqual(h.session.readReview.mock.calls[0]?.arguments, [other, "r-5"]);
	assert.equal(h.session.submitVersion.mock.callCount(), 0);
	const askedAt = new Date(found.requestedAt).toLocaleString(undefined, {
		dateStyle: "medium",
		timeStyle: "short",
	});
	// It names the reviewed work, never "this item": a copy of the node can hold the same key.
	assert.deepEqual(h.flow.view().result[0], {
		tag: "h2",
		text: `Latest review of ${isolated("Retro board")}, ${askedAt}`,
	});
});

await test("the file's button with a single team opens the review, and the slower plain read does not clear its message", async () => {
	const h = setup();
	const releases: (() => void)[] = [];
	h.session.getTeam.mock.mockImplementation(async () => {
		// oxlint-disable-next-line promise/avoid-new -- The test answers the two parallel reads in the order it chooses.
		await new Promise<void>((resolve) => {
			releases.push(resolve);
		});
		return ok(detail([{ ...board, latestReview }, untitled]));
	});
	h.session.findSourceReview.mock.mockImplementation(async () => ok({ latest: found }));
	h.session.readReview.mock.mockImplementation(async () => {
		// oxlint-disable-next-line promise/avoid-new -- The review read stays open, as a slow one does.
		await new Promise<void>(() => {
			/* Never answers. */
		});
		return ok(review);
	});
	h.flow.showFeedback(sourceKey);
	h.flow.setTeams([team]);
	await setImmediate();
	// The plain read of the team and the quiet read of the relaunch run in parallel.
	assert.equal(releases.length, 2);
	releases[1]?.();
	await setImmediate();
	assert.equal(h.flow.view().message, "Reading the review…");
	releases[0]?.();
	await setImmediate();
	assert.equal(h.flow.view().message, "Reading the review…");
	assert.equal(h.flow.view().target, "7");
	assert.deepEqual(h.session.readReview.mock.calls[0]?.arguments, [team, "r-5"]);
});

await test("the file's button while a submission runs opens nothing, and does not open later", async () => {
	const h = setup();
	h.session.findSourceReview.mock.mockImplementation(async () => ok({ latest: found }));
	await ready(h);
	let finish: (() => void) | undefined;
	h.session.submitVersion.mock.mockImplementationOnce(async () => {
		// oxlint-disable-next-line promise/avoid-new -- The submission stays open while the button is chosen.
		await new Promise<void>((resolve) => {
			finish = resolve;
		});
		return refused(documented(500, "unavailable"));
	});
	const submitting = h.flow.submit();
	h.flow.showFeedback(sourceKey);
	await setImmediate();
	finish?.();
	await submitting;
	await setImmediate();
	assert.equal(h.session.findSourceReview.mock.callCount(), 0);
	assert.equal(h.session.readReview.mock.callCount(), 0);
});

await test("a slow answer to the file's button does not replace the review that the member asked for meanwhile", async () => {
	const h = setup();
	await ready(h);
	let answer: (() => void) | undefined;
	h.session.findSourceReview.mock.mockImplementation(async () => {
		// oxlint-disable-next-line promise/avoid-new -- The lookup answers after the member's own review started.
		await new Promise<void>((resolve) => {
			answer = resolve;
		});
		return ok({ latest: found });
	});
	h.flow.showFeedback(sourceKey);
	await setImmediate();
	await h.flow.submit();
	const before = h.session.readReview.mock.calls.map((call) => call.arguments[1]);
	assert.equal(before.length, 1);
	answer?.();
	await setImmediate();
	assert.deepEqual(
		h.session.readReview.mock.calls.map((call) => call.arguments[1]),
		before,
	);
});

for (const [name, act, kept] of [
	["chose another item", async (h: Harness) => h.flow.chooseTarget("8"), "8"],
	[
		"opened the review of another item",
		async (h: Harness) => {
			h.flow.chooseTarget("8");
			await h.flow.showLatest();
		},
		"8",
	],
	[
		"chose another item and then New work again",
		async (h: Harness) => {
			h.flow.chooseTarget("8");
			h.flow.chooseTarget("new");
		},
		"new",
	],
	[
		"sent work that Hephaestus refused",
		async (h: Harness) => {
			h.session.submitVersion.mock.mockImplementationOnce(async () =>
				refused(documented(500, "unavailable")),
			);
			await h.flow.submit();
		},
		"new",
	],
] as const) {
	for (const held of ["lookup", "read of the team"] as const) {
		await test(`a slow ${held} after the file's button opens nothing when the member ${name} meanwhile`, async () => {
			const h = setup();
			const items = detail([
				board,
				{ ...untitled, latestReview: { ...latestReview, reviewId: "r-8" } },
			]);
			h.session.getTeam.mock.mockImplementation(async () => ok(items));
			await ready(h);
			const releases: (() => void)[] = [];
			async function hold<T>(value: T) {
				// oxlint-disable-next-line promise/avoid-new -- The relaunch's read answers after the member acted.
				await new Promise<void>((resolve) => {
					releases.push(resolve);
				});
				return value;
			}
			if (held === "read of the team") {
				h.session.getTeam.mock.mockImplementation(async () => hold(ok(items)));
			}
			h.session.findSourceReview.mock.mockImplementation(async () =>
				held === "lookup" ? hold(ok({ latest: found })) : ok({ latest: found }),
			);
			h.flow.showFeedback(sourceKey);
			await setImmediate();
			assert.equal(releases.length, 1);
			await act(h);
			for (const release of releases) {
				release();
			}
			await setImmediate();
			await setImmediate();
			assert.equal(h.flow.view().target, kept);
			assert.ok(
				!h.session.readReview.mock.calls.some((call) => call.arguments[1] === found.reviewId),
			);
		});
	}
}

await test("the file's button opens a review found in another team over the review open in this one", async () => {
	const h = setup();
	h.session.getTeam.mock.mockImplementation(async () =>
		ok(detail([{ ...board, latestReview }, untitled])),
	);
	h.session.findSourceReview.mock.mockImplementation(async (asked) =>
		ok(asked.teamId === other.teamId ? { latest: found } : {}),
	);
	await ready(h, [team, other]);
	await choose(h, team);
	h.flow.chooseTarget("7");
	await h.flow.showLatest();
	assert.deepEqual(h.session.readReview.mock.calls.at(-1)?.arguments, [
		team,
		latestReview.reviewId,
	]);
	h.flow.showFeedback(sourceKey);
	for (let turn = 0; turn < 4; turn += 1) {
		await setImmediate();
	}
	assert.deepEqual(h.session.readReview.mock.calls.at(-1)?.arguments, [other, found.reviewId]);
	assert.equal(
		h.flow.view().team,
		h.flow.view().teams.find(({ label }) => label.startsWith(isolated(other.teamName)))?.value,
	);
});

await test("the file's button leaves the panel on the selection, and says nothing, without feedback to open", async () => {
	const h = setup();
	await ready(h, [other]);
	const answers: (Answer<HostSourceReview> | undefined)[] = [
		ok({}),
		refused({ status: 0 }),
		refused({ status: 429, retryAfterMs: 1000 }),
		ok({ latest: { ...found, itemId: 99 } }),
	];
	for (const answer of answers) {
		h.session.findSourceReview.mock.mockImplementationOnce(async () => answer);
		h.flow.showFeedback(sourceKey);
		await setImmediate();
		await setImmediate();
	}
	h.session.findSourceReview.mock.mockImplementationOnce(async () => {
		throw new Error("offline");
	});
	h.flow.showFeedback(sourceKey);
	await setImmediate();
	assert.equal(h.session.findSourceReview.mock.callCount(), answers.length + 1);
	assert.equal(h.session.readReview.mock.callCount(), 0);
	assert.equal(h.flow.view().target, "new");
	assert.equal(h.flow.view().message, "");
	assert.deepEqual(h.flow.view().result, []);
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
