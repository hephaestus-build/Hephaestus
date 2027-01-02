import { fireEvent, screen, waitFor } from "@testing-library/react";
import { http, HttpResponse } from "msw";
import { beforeAll, beforeEach, expect, it } from "vitest";
import type { SavedCase } from "@/api/types.gen";
import {
	callDetails,
	callJournal,
	reviewCall,
} from "@/areas/evaluation/traces/review-call-fixtures";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import type { Wire } from "@/lib/dates";
import { stringifySearch } from "@/lib/router-search";
import { definitionOf } from "@/mocks/fixtures/practice";
import { server } from "@/mocks/server";
import { exampleWireReference } from "@/stories/integrations/test-data";
import { loadRouteCode, renderRouteAt, ROUTE_RENDER_WAIT } from "@/test/router-harness";
import { practiceSetupHandlers, practicesHandlers, wirePractice } from "./-practice-server";

const slug = "explain-the-change";
const route = "/w/acme/admin/practices";
const at = route + stringifySearch(detailSearch({ kind: "practice", id: slug }));
const practice = wirePractice({
	slug,
	definition: definitionOf({ name: "Explain the change", criteria: "Give a reason." }),
});
const current = {
	...practice.currentVersion,
	status: {
		state: "IN_USE",
		testState: "TESTED",
		needsExpectation: false,
		removed: false,
		workflow: { kind: "STANDARD", itemKind: "pull_request" },
	},
};
const previous = {
	...current,
	id: "495",
	number: 3,
	status: { ...current.status, state: "PUBLISHED" },
};
const draft = {
	...current,
	id: "502",
	number: 2,
	status: { ...current.status, state: "DRAFT", testState: "NOT_TESTED", needsExpectation: true },
};
const workflowPath = "*/workspaces/acme/practices/explain-the-change/workflow";
const draftPath = "*/workspaces/acme/practice-drafts/explain-the-change";
const usePath = "*/workspaces/acme/practices/explain-the-change/use";
const pin = { practiceSlug: slug, expectedVersionId: "501", versionId: "502" };

const workflowDraft = {
	workflow: slug,
	state: "current",
	history: [],
	versions: [],
	setting: { mode: "manual", cases: [], revision: 0 },
};

function preview(candidate?: typeof current) {
	return {
		practiceSlug: slug,
		practiceState: "ACTIVE",
		expectedVersionId: current.id,
		current,
		candidate,
		previousUse: previous,
		choices: [],
		standardInstructions: candidate?.definition?.criteria ?? "Give a reason.",
		changedFields: [],
		targets: [
			{
				practiceSlug: slug,
				name: "Explain the change",
				expectedVersionId: current.id,
				before: current,
				after: candidate,
				testState: candidate?.status.testState ?? "TESTED",
				needsExpectation: candidate?.status.needsExpectation ?? false,
			},
		],
	};
}
beforeAll(async () => loadRouteCode(route), ROUTE_RENDER_WAIT.timeout);
beforeEach(() =>
	server.use(
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
		...practicesHandlers([practice]),
		...practiceSetupHandlers(),
	),
);

it("opens the saved version by ID and asks about the expectation before publishing and using it", async () => {
	const writes: unknown[] = [];
	const reads: (string | null)[] = [];
	const revised = { ...draft, definition: definitionOf({ criteria: "Name the risk." }) };
	let candidate: typeof revised | undefined;
	server.use(
		http.get(workflowPath, ({ request }) => {
			reads.push(new URL(request.url).searchParams.get("versionId"));
			return HttpResponse.json(preview(candidate));
		}),
		http.put(draftPath, async ({ request }) => {
			writes.push(await request.json());
			candidate = revised;
			return HttpResponse.json([{ slug, versionId: draft.id, warnings: [] }]);
		}),
		http.post(`${draftPath}/publish`, async ({ request }) => {
			writes.push(await request.json());
			candidate = {
				...revised,
				status: { ...revised.status, state: "PUBLISHED", needsExpectation: false },
			};
			return HttpResponse.json([
				{
					practiceSlug: slug,
					versionId: draft.id,
					versionNumber: 2,
					testState: "NOT_TESTED",
					expectation: "NEW",
				},
			]);
		}),
		http.post(usePath, async ({ request }) => {
			writes.push(await request.json());
			candidate = undefined;
			return HttpResponse.json([practice]);
		}),
	);
	renderRouteAt(at);
	const box = await screen.findByRole("textbox", { name: "What to look for" }, ROUTE_RENDER_WAIT);
	fireEvent.change(box, { target: { value: "Name the risk." } });
	fireEvent.click(screen.getByRole("button", { name: "Save draft" }));
	const publish = await screen.findByRole("button", { name: "Publish without testing" });
	await waitFor(() => expect(reads).toContain("502"));
	fireEvent.click(publish);
	expect(writes).toHaveLength(1);
	fireEvent.click(screen.getByRole("radio", { name: "No" }));
	fireEvent.change(screen.getByRole("textbox", { name: /Reason for/u }), {
		target: { value: "  It asks about risk.  " },
	});
	fireEvent.click(screen.getByRole("checkbox", { name: /Publish without a test/u }));
	fireEvent.click(publish);
	const use = await screen.findByRole("button", { name: "Use this version" });
	expect(writes).toHaveLength(2);
	fireEvent.click(screen.getByRole("checkbox", { name: /Use without a test/u }));
	fireEvent.click(use);
	await waitFor(() =>
		expect(writes).toStrictEqual([
			{ expectedVersionId: "501", baseVersionId: "501", instructions: "Name the risk." },
			{
				targets: [{ ...pin, expectation: "NEW", reason: "It asks about risk." }],
				confirmNotTested: true,
			},
			{ targets: [pin] },
		]),
	);
});

it("uses the previous use even when the version number is higher", async () => {
	const writes: unknown[] = [];
	server.use(
		http.get(workflowPath, () => HttpResponse.json(preview())),
		http.post(usePath, async ({ request }) => {
			writes.push(await request.json());
			return HttpResponse.json([practice]);
		}),
	);
	renderRouteAt(at);
	fireEvent.click(
		await screen.findByRole("button", { name: /Go back to Version 3/u }, ROUTE_RENDER_WAIT),
	);
	expect(writes).toHaveLength(0);
	fireEvent.click(screen.getByRole("button", { name: "Use this version" }));
	await waitFor(() => expect(writes).toStrictEqual([{ targets: [{ ...pin, versionId: "495" }] }]));
});

it("keeps typed instructions after a conflict and asks before saving over a newer version", async () => {
	const writes: unknown[] = [];
	let latest = current;
	server.use(
		http.get(workflowPath, () =>
			HttpResponse.json({
				...preview(),
				current: latest,
				expectedVersionId: latest.id,
				standardInstructions: latest.definition?.criteria,
			}),
		),
		http.put(draftPath, async ({ request }) => {
			writes.push(await request.json());
			latest = {
				...current,
				id: "506",
				number: 6,
				definition: definitionOf({ criteria: "Give two reasons." }),
			};
			return HttpResponse.json(
				{
					status: 409,
					detail: "The version changed.",
					conflicts: [
						{
							practiceSlug: slug,
							currentVersionId: "506",
							by: { displayName: "Sam" },
							changed: [
								{ field: "Review criteria", before: "Give a reason.", after: "Give two reasons." },
							],
						},
					],
				},
				{ status: 409 },
			);
		}),
	);
	renderRouteAt(at);
	const box = await screen.findByRole("textbox", { name: "What to look for" }, ROUTE_RENDER_WAIT);
	fireEvent.change(box, { target: { value: "Describe the risk." } });
	fireEvent.click(screen.getByRole("button", { name: "Save draft" }));
	await screen.findByText(/Saved by Sam/u);
	fireEvent.click(screen.getByRole("button", { name: "Refresh preview" }));
	const overwrite = await screen.findByRole("button", { name: "Save my edits over this version" });
	expect(screen.getByDisplayValue("Describe the risk.")).toBe(box);
	expect(writes).toHaveLength(1);
	fireEvent.click(overwrite);
	await waitFor(() =>
		expect(writes[1]).toStrictEqual({
			instructions: "Describe the risk.",
			expectedVersionId: "506",
			baseVersionId: "506",
		}),
	);
});

function folderFile(path: string, text: string) {
	const file = new File([text], path);
	Object.defineProperties(file, {
		webkitRelativePath: { value: `change/${path}` },
		arrayBuffer: { value: async () => new TextEncoder().encode(text).buffer },
	});
	return file;
}

async function importNewPractice() {
	renderRouteAt(route);
	fireEvent.click(
		await screen.findByRole("button", { name: "Import practice folder" }, ROUTE_RENDER_WAIT),
	);
	const input = await screen.findByLabelText("Practice folder");
	fireEvent.change(input, { target: { files: [folderFile("practice.md", "# Check links")] } });
	fireEvent.click(await screen.findByRole("button", { name: "Save draft from files" }));
}

it("creates only a draft at the folder name, without a version to replace", async () => {
	const writes: unknown[] = [];
	server.use(
		http.get("*/workspaces/acme/practices/change/workflow", () =>
			HttpResponse.json({ status: 404, title: "Practice not found" }, { status: 404 }),
		),
		http.put("*/workspaces/acme/practice-drafts/change", async ({ request }) => {
			writes.push(await request.json());
			return HttpResponse.json([
				{ slug: "change", state: "DRAFT", versionId: "650", warnings: [] },
			]);
		}),
	);
	await importNewPractice();
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	expect(writes).toStrictEqual([{ files: { "practice.md": "# Check links" } }]);
});

it("refuses a folder name that already belongs to a practice before sending the files", async () => {
	const writes: unknown[] = [];
	server.use(
		http.put("*/workspaces/acme/practice-drafts/change", async ({ request }) => {
			writes.push(await request.json());
			return HttpResponse.json([]);
		}),
	);
	await importNewPractice();
	await screen.findByText(/A practice or draft already has this identifier/u);
	expect(writes).toStrictEqual([]);
});

it("keeps the folder if another admin created the practice after the name check", async () => {
	server.use(
		http.get("*/workspaces/acme/practices/change/workflow", () =>
			HttpResponse.json({ status: 404, title: "Practice not found" }, { status: 404 }),
		),
		http.put("*/workspaces/acme/practice-drafts/change", () =>
			HttpResponse.json(
				{ status: 400, errors: { expectedVersionId: ["A version is required."] } },
				{ status: 400 },
			),
		),
	);
	await importNewPractice();
	await screen.findByText(/A practice or draft already has this identifier/u);
	screen.getByText("practice.md");
});

async function openStoppedPractice() {
	const writes: unknown[] = [];
	const blockedReason =
		"An update could not convert this version, because its script does not load. Save new instructions or a corrected workflow package, then publish and use that version. After that, resume the practice.";
	const stopped = {
		...current,
		definition: definitionOf({
			name: "Explain the change",
			criteria: "Give a reason.",
			script: "export default 1;",
		}),
		status: { ...current.status, blockedReason },
	};
	let saved = false;
	server.use(
		...practicesHandlers([
			{
				...practice,
				state: "STOPPED",
				currentVersion: { ...practice.currentVersion, definition: stopped.definition },
			},
		]),
		http.get(workflowPath, () =>
			HttpResponse.json({
				...preview(saved ? draft : undefined),
				practiceState: "STOPPED",
				current: stopped,
			}),
		),
		http.put(draftPath, async ({ request }) => {
			writes.push(await request.json());
			saved = true;
			return HttpResponse.json([{ slug, versionId: draft.id, warnings: [] }]);
		}),
	);
	renderRouteAt(at);
	await screen.findByText(blockedReason, {}, ROUTE_RENDER_WAIT);
	screen.getByText("Version 1 · Practice script");
	expect(screen.getByRole("button", { name: "Resume practice" }).hasAttribute("disabled")).toBe(
		true,
	);
	expect(screen.queryByRole("button", { name: "Test workflow" })).toBeNull();
	fireEvent.click(screen.getByRole("button", { name: "Practice script" }));
	await screen.findByRole("button", { name: "Copy practice script" });
	fireEvent.click(screen.getByRole("button", { name: "Change" }));
	await screen.findByRole("textbox", { name: "What to look for" });
	return writes;
}

it("replaces a stopped script with the existing instructions", async () => {
	const writes = await openStoppedPractice();
	fireEvent.click(screen.getByRole("button", { name: "Save draft" }));
	await waitFor(() =>
		expect(writes).toStrictEqual([
			{ expectedVersionId: "501", baseVersionId: "501", instructions: "Give a reason." },
		]),
	);
	await screen.findByRole("button", { name: "Test workflow" });
	screen.getByRole("button", { name: "Publish without testing" });
});

it("replaces a stopped script with a workflow", async () => {
	const writes = await openStoppedPractice();
	const base = { draftRevision: 3, practices: { [slug]: "501" } };
	server.use(
		http.post("*/workspaces/acme/calibration/workflow", () =>
			HttpResponse.json({
				...workflowDraft,
				...base,
				draft: "61",
				files: { "workflow.ts": "export default 1;" },
			}),
		),
	);
	const files = {
		"practice.md": "# Explain the change",
		"workflow.ts": "export default 1;",
	};
	fireEvent.change(screen.getByLabelText("Practice folder"), {
		target: { files: Object.entries(files).map(([path, text]) => folderFile(path, text)) },
	});
	fireEvent.click(await screen.findByRole("button", { name: "Save draft from files" }));
	await waitFor(() =>
		expect(writes).toStrictEqual([{ expectedVersionId: "501", shared: [], files }]),
	);
	await screen.findByRole("button", { name: "Test workflow" });
	screen.getByRole("button", { name: "Publish without testing" });
	// The admin replaces their own draft, so the next save names it and nobody asks again.
	// The panel shows the saved version with "Change" closed.
	fireEvent.click(screen.getByRole("button", { name: "Change" }));
	fireEvent.change(screen.getByLabelText("Practice folder"), {
		target: { files: Object.entries(files).map(([path, text]) => folderFile(path, text)) },
	});
	const again = await screen.findByRole("button", { name: "Save draft from files" });
	await waitFor(() => expect(again.hasAttribute("disabled")).toBe(false));
	fireEvent.click(again);
	await waitFor(() => expect(writes).toHaveLength(2));
	expect(writes[1]).toMatchObject({ workflowBase: { ...base, expectedVersion: "61" } });
});

it("tells the admin about a newer workflow draft before a folder replaces it", async () => {
	const writes: unknown[] = [];
	const files = {
		"practice.md": "# Explain the change",
		"workflow.ts": "export default 2;",
	};
	const base = { draftRevision: 4, practices: { [slug]: "501" } };
	let reads = 0;
	server.use(
		http.get(workflowPath, () => HttpResponse.json(preview())),
		http.post("*/workspaces/acme/calibration/workflow", () => {
			reads += 1;
			return HttpResponse.json({
				...workflowDraft,
				...base,
				draft: "62",
				files: { "workflow.ts": "export default 1;" },
			});
		}),
		http.put(
			draftPath,
			async ({ request }) => {
				writes.push(await request.json());
				return HttpResponse.json(
					{ status: 409, detail: "This workflow has a newer draft." },
					{ status: 409 },
				);
			},
			{ once: true },
		),
		http.put(draftPath, async ({ request }) => {
			writes.push(await request.json());
			return HttpResponse.json([{ slug, versionId: draft.id, warnings: [] }]);
		}),
	);
	renderRouteAt(at);
	const input = await screen.findByLabelText("Practice folder", {}, ROUTE_RENDER_WAIT);
	fireEvent.change(input, {
		target: { files: Object.entries(files).map(([path, text]) => folderFile(path, text)) },
	});
	fireEvent.click(await screen.findByRole("button", { name: "Save draft from files" }));
	await screen.findByText(/This workflow has a newer draft/u);
	expect(reads).toBe(0);
	fireEvent.click(screen.getByRole("button", { name: "Refresh preview" }));
	await waitFor(() => expect(screen.queryByText(/This workflow has a newer draft/u)).toBeNull());
	expect(writes).toHaveLength(1);
	fireEvent.click(await screen.findByRole("button", { name: "Save draft from files" }));
	await waitFor(() =>
		expect(writes).toStrictEqual([
			{ expectedVersionId: "501", shared: [], files },
			{
				expectedVersionId: "501",
				shared: [],
				files,
				workflowBase: { ...base, expectedVersion: "62" },
			},
		]),
	);
});

it("sends a folder to the open practice with the version in use and retains it on refusal", async () => {
	const writes: unknown[] = [];
	server.use(
		http.get(workflowPath, () => HttpResponse.json(preview())),
		http.put(draftPath, async ({ request }) => {
			writes.push(await request.json());
			return HttpResponse.json(
				{
					status: 422,
					detail: "Check the folder.",
					problems: [{ file: "practice.md", line: 2, message: "The name is missing." }],
				},
				{ status: 422 },
			);
		}),
	);
	renderRouteAt(at);
	const input = await screen.findByLabelText("Practice folder", {}, ROUTE_RENDER_WAIT);
	const text = "---\nkind: change\n---";
	fireEvent.change(input, { target: { files: [folderFile("practice.md", text)] } });
	fireEvent.click(await screen.findByRole("button", { name: "Save draft from files" }));
	await waitFor(() => expect(writes).toHaveLength(1));
	const refused = await screen.findByText("We could not apply this change");
	expect(refused.parentElement?.textContent).toContain("practice.md:2: The name is missing.");
	expect(writes).toStrictEqual([
		{ expectedVersionId: "501", shared: [], files: { "practice.md": text } },
	]);
	screen.getByRole("button", { name: "Save draft from files" });
});

it("tests the saved draft on the supplied work and publishes the version that answered", async () => {
	const writes: unknown[] = [];
	const itemUrl = "https://github.com/example/project/pull/42";
	const trial = {
		id: "own",
		status: "RUNNING",
		practiceVersionId: draft.id,
		practiceVersionNumber: draft.number,
		practiceSlug: slug,
		currentVersion: false,
		practiceState: "ACTIVE",
		itemId: "25",
		createdAt: "2026-10-01T10:00:00Z",
		outcomeRemoved: false,
	};
	let saved = draft;
	server.use(
		http.get(workflowPath, () => HttpResponse.json(preview(saved))),
		http.post("*/workspaces/acme/practice-trials", async ({ request }) => {
			writes.push(await request.json());
			return HttpResponse.json(trial, { status: 202 });
		}),
		http.get("*/workspaces/acme/practice-trials/own", () => {
			saved = { ...draft, status: { ...draft.status, testState: "TESTED" } };
			return HttpResponse.json({
				...trial,
				status: "COMPLETE",
				outcome: {
					outcome: "MET",
					summary: "It gives a reason.",
					explanation: "It explains why.",
					problems: [],
					citations: [],
				},
			});
		}),
		http.post(`${draftPath}/publish`, async ({ request }) => {
			writes.push(await request.json());
			saved = {
				...saved,
				status: { ...saved.status, state: "PUBLISHED", needsExpectation: false },
			};
			return HttpResponse.json([
				{ practiceSlug: slug, versionId: draft.id, testState: "TESTED", versionNumber: 2 },
			]);
		}),
	);
	renderRouteAt(at);
	fireEvent.click(await screen.findByRole("button", { name: "Test workflow" }, ROUTE_RENDER_WAIT));
	fireEvent.change(await screen.findByRole("textbox", { name: "Work URL" }), {
		target: { value: itemUrl },
	});
	fireEvent.click(screen.getByRole("button", { name: "Start test" }));
	await screen.findByText("It gives a reason.");
	const publish = await screen.findByRole("button", { name: "Publish" });
	fireEvent.click(screen.getByRole("radio", { name: "Yes" }));
	fireEvent.change(screen.getByRole("textbox", { name: /Reason for/u }), {
		target: { value: "The rule is unchanged." },
	});
	fireEvent.click(publish);
	await screen.findByRole("button", { name: "Use this version" });
	expect(writes).toStrictEqual([
		{ practiceSlug: slug, practiceVersionId: draft.id, itemUrl },
		{
			confirmNotTested: false,
			targets: [{ ...pin, expectation: "SAME", reason: "The rule is unchanged." }],
		},
	]);
});

it("hides the test badge when the current version needs no test", async () => {
	server.use(
		http.get(workflowPath, () =>
			HttpResponse.json({
				...preview(),
				current: { ...current, status: { ...current.status, testState: "NOT_NEEDED" } },
			}),
		),
	);
	renderRouteAt(at);
	await screen.findByText("Version 1 · Standard", {}, ROUTE_RENDER_WAIT);
	expect(screen.queryByText("No test needed")).toBeNull();
});

const casesPath = "*/workspaces/acme/calibration/test-cases";
const comparisons = "*/workspaces/acme/practice-trials/comparisons";
const saved = {
	caseRef: "case-1",
	itemId: "52",
	reference: exampleWireReference({
		id: "52",
		provider: "GITHUB",
		kind: "pull_request",
		path: "example/project",
		title: "Keep the cart",
		nativeLabel: "#12",
	}),
	itemVersion: "d543a2f",
	capturedAt: "2026-01-01T00:00:00Z",
	expiresAt: "2099-01-01T00:00:00Z",
	note: "Private answer",
	noteEditedAt: "2026-01-02T00:00:00Z",
	limitations: [],
} satisfies Wire<SavedCase>;
const testCase = { ...saved, id: saved.caseRef, expectations: [] };
function estimate(ids: string[]) {
	return {
		currency: "USD",
		limitations: [],
		versions: ids.map((practiceVersionId, index) => ({
			practiceVersionId,
			version: index + 1,
			scope: "Description",
			model: "Review model",
		})),
	};
}
async function press(name: string | RegExp) {
	fireEvent.click(await screen.findByRole("button", { name }, ROUTE_RENDER_WAIT));
}
async function openCalibration(compare = false) {
	server.use(http.get(workflowPath, () => HttpResponse.json(preview(draft))));
	renderRouteAt(at);
	await press(compare ? "Compare versions" : "Test on saved work");
	await screen.findByText("Your saved work", {}, ROUTE_RENDER_WAIT);
}
function savingWork() {
	const writes: unknown[] = [];
	let rows: (typeof testCase)[] = [];
	server.use(
		http.get(casesPath, () => HttpResponse.json({ content: rows })),
		http.post(casesPath, async ({ request }) => {
			writes.push(await request.json());
			if (writes.length === 1) {
				return HttpResponse.json(
					{ status: 422, detail: "Check the submitted work." },
					{ status: 422 },
				);
			}
			rows = [testCase];
			return HttpResponse.json(testCase, { status: 201 });
		}),
		http.put(`${casesPath}/case-1/note`, async ({ request }) => {
			writes.push(await request.json());
			rows = [{ ...testCase, note: "Revised answer" }];
			return HttpResponse.json(rows[0]);
		}),
		http.delete(`${casesPath}/case-1`, () => {
			rows = [];
			return new HttpResponse(null, { status: 204 });
		}),
	);
	return writes;
}
it("keeps a refused save, saves work with a note, edits the note and deletes the work", async () => {
	const writes = savingWork();
	await openCalibration();
	const itemUrl = "https://github.com/example/project/pull/12";
	fireEvent.change(screen.getByRole("textbox", { name: "Work URL" }), {
		target: { value: itemUrl },
	});
	fireEvent.change(screen.getByRole("textbox", { name: "Note" }), {
		target: { value: saved.note },
	});
	await press("Save work");
	await screen.findByText("Check the submitted work.");
	await press("Save work");
	await screen.findByRole("button", { name: "Review plan" });
	fireEvent.change(screen.getByDisplayValue(saved.note), {
		target: { value: "Revised answer" },
	});
	await press("Save note");
	await screen.findByRole("button", { name: "Review plan" });
	screen.getByDisplayValue("Revised answer");
	await press(/Delete saved work .*Keep the cart #12.*GitHub.*d543a2f.*row 1/u);
	expect(screen.getByRole("alertdialog").textContent).toContain("Keep the cart");
	await press("Delete saved work");
	await screen.findByText(/No saved work yet/u);
	const body = {
		trial: { practiceSlug: slug, practiceVersionId: draft.id, itemUrl },
		note: saved.note,
	};
	expect(writes).toStrictEqual([body, body, { note: "Revised answer" }]);
});
function runningTest() {
	const plans: unknown[] = [];
	const starts: unknown[] = [];
	const keys: (string | null)[] = [];
	let cancelled = false;
	const call = reviewCall("Check the answer", { id: "c1" });
	const denied = reviewCall("Read linked work", {
		id: "c2",
		kind: "WORKFLOW",
		state: "FAILED",
		failureReason: "NO_ACCESS",
		contentState: "HIDDEN",
	});
	const calls = "*/workspaces/acme/evaluation/traces/reviews/review-1/calls";
	server.use(
		http.get(calls, () => HttpResponse.json(callJournal("review-1", [call, denied]))),
		http.get(`${calls}/c1`, () =>
			HttpResponse.json({ ...callDetails(call), answer: { answer: "A stored answer" } }),
		),
		http.get(casesPath, ({ request }) =>
			HttpResponse.json(
				new URL(request.url).searchParams.get("cursor") === "next"
					? { content: [testCase] }
					: { content: [], nextCursor: "next" },
			),
		),
		http.post(`${comparisons}/plan`, async ({ request }) => {
			plans.push(await request.json());
			return HttpResponse.json({ ...estimate([draft.id]), estimatedCost: 0.65 });
		}),
		http.post(comparisons, async ({ request }) => {
			starts.push(await request.json());
			keys.push(request.headers.get("Idempotency-Key"));
			return starts.length === 1
				? HttpResponse.json({ status: 503, detail: "Try the same start again." }, { status: 503 })
				: HttpResponse.json({ comparisonId: "abc", reviewIds: ["review-1"] }, { status: 202 });
		}),
		http.get(`${comparisons}/abc`, () =>
			HttpResponse.json({
				comparisonId: "abc",
				saved,
				startedAt: "2026-01-03T00:00:00Z",
				tests: [
					{
						reviewId: "review-1",
						practiceVersionId: draft.id,
						version: 2,
						state: cancelled ? "incomplete" : "running",
						reason: cancelled ? "CANCELLED_BY_REQUESTER" : undefined,
					},
				],
			}),
		),
		http.post("*/workspaces/acme/practices/reviews/review-1/cancel", () => {
			cancelled = true;
			return new HttpResponse(null, { status: 204 });
		}),
	);
	return { plans, starts, keys };
}
it("follows an empty page, repeats a failed start with the same key, then cancels the test", async () => {
	const { plans, starts, keys } = runningTest();
	await openCalibration();
	await press("Show more saved work");
	await press(/Choose .*Keep the cart #12.*GitHub.*d543a2f/u);
	await press("Review plan");
	await screen.findByText(/about \$0.65/u);
	expect(starts).toHaveLength(0);
	await press("Start test");
	await screen.findByText("Try the same start again.");
	await press("Start test");
	await press("View review calls");
	await press(/Call details for Check the answer/u);
	await screen.findByText(/A stored answer/u, undefined, ROUTE_RENDER_WAIT);
	expect(screen.queryByRole("button", { name: /Call details for Read linked work/u })).toBeNull();
	await press(/Cancel test/u);
	await screen.findByText("You cancelled this test.");
	const request = { caseRef: saved.caseRef, practiceVersionIds: [draft.id] };
	expect(plans).toStrictEqual([request]);
	expect(starts).toStrictEqual([request, request]);
	expect(keys[0]).toStrictEqual(expect.any(String));
	expect(keys[1]).toBe(keys[0]);
});
const answered = {
	reviewId: "review-1",
	practiceVersionId: current.id,
	version: 1,
	model: "Used model",
	state: "finished",
	outcome: {
		outcome: "MET",
		summary: "Answer 1",
		explanation: "Result 1",
		citations: [],
		problems: [],
	},
};
const stillRunning = {
	...answered,
	reviewId: "review-2",
	practiceVersionId: draft.id,
	version: 2,
	state: "running",
	outcome: undefined,
};
it("shows one result for each version side by side and hides the report if access ends", async () => {
	let rows = [testCase];
	server.use(
		http.get(casesPath, () => HttpResponse.json({ content: rows })),
		http.post(`${comparisons}/plan`, () => HttpResponse.json(estimate([current.id, draft.id]))),
		http.post(comparisons, () =>
			HttpResponse.json(
				{ comparisonId: "compare", reviewIds: ["review-1", "review-2"] },
				{ status: 202 },
			),
		),
		http.get(`${comparisons}/compare`, () =>
			HttpResponse.json({
				comparisonId: "compare",
				saved,
				startedAt: "2026-01-03T00:00:00Z",
				tests: [answered, stillRunning],
			}),
		),
		http.post("*/workspaces/acme/practices/reviews/review-2/cancel", () => {
			rows = [];
			return HttpResponse.json({ status: 404, detail: "another admin" }, { status: 404 });
		}),
	);
	await openCalibration(true);
	await press(/Choose .*Keep the cart #12.*GitHub.*d543a2f/u);
	await press("Review plan");
	await screen.findByText("No cost estimate is available.");
	await press("Start tests");
	await screen.findByText("Result 1");
	expect(screen.getAllByText("Used model")).toHaveLength(2);
	await press(/Cancel test/u);
	await screen.findByText(/This saved work is unavailable/u);
	expect(screen.queryByText("Keep the cart")).toBeNull();
	expect(screen.queryByText(/Private answer/u)).toBeNull();
	expect(screen.queryByText("Result 1")).toBeNull();
	expect(screen.queryByText("another admin")).toBeNull();
});
async function unavailableWork(condition: string) {
	server.use(
		http.get(casesPath, () =>
			HttpResponse.json({
				content: [
					condition === "expired" ? { ...testCase, expiresAt: "2001-01-01T00:00:00Z" } : testCase,
				],
			}),
		),
		http.post(`${comparisons}/plan`, () =>
			HttpResponse.json({ status: 404, detail: condition }, { status: 404 }),
		),
	);
	await openCalibration();
	if (condition !== "expired") {
		await press(/Choose .*Keep the cart #12.*GitHub.*d543a2f/u);
		await press("Review plan");
	}
}
it.each(["expired", "another admin", "unknown"])(
	"hides unavailable work and its note for %s",
	async (condition) => {
		await unavailableWork(condition);
		await screen.findByText(/This saved work is unavailable/u);
		expect(screen.queryByText("Keep the cart")).toBeNull();
		expect(screen.queryByText(saved.note)).toBeNull();
		expect(screen.queryByDisplayValue(saved.note)).toBeNull();
		expect(screen.queryByText(/d543a2f/u)).toBeNull();
	},
);
