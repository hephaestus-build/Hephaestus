import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it, vi } from "vitest";

import type { PracticeProposal } from "@/api/types.gen";
import { definitionOf } from "@/mocks/fixtures/practice";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

import { practiceSetupHandlers, practicesHandlers, wirePractice } from "./-practice-server";

const path = "/w/acme/practices?view=workspace";
const manage = "/w/acme/practices/50/manage";
const versions = "/w/acme/practices/50/versions";
beforeAll(async () => loadRouteCode(path, versions, manage), ROUTE_RENDER_WAIT.timeout);

const proposal: PracticeProposal = {
	etag: '"first"',
	slug: "explain-the-change",
	kind: "scm.pull_request",
	state: "ACTIVE",
	versionId: "505",
	versionNumber: 5,
	expectedVersionId: "501",
	definition: definitionOf({ criteria: "Explain the risk." }),
	trialState: "NOT_TRIED",
};

const savedDraft: PracticeProposal = { ...proposal, state: "DRAFT", expectedVersionId: "505" };

function setup(saved: PracticeProposal, versionNumber = 1) {
	const writes: unknown[] = [];
	const draft = saved.state === "DRAFT";
	const practice = {
		...wirePractice({
			slug: saved.slug,
			definition: definitionOf({ name: "Explain the change" }),
			versionNumber,
			versionId: saved.expectedVersionId,
		}),
		state: saved.state,
		etag: saved.etag,
	};
	const requests: (string | null)[] = [];
	const cases = [practice];
	server.use(
		http.get("*/workspaces/acme/practice-drafts/proposals", () =>
			HttpResponse.json(writes.length > 0 ? [] : [saved]),
		),
		http.get("*/workspaces/acme/practices/explain-the-change/workflow", ({ request }) => {
			requests.push(new URL(request.url).searchParams.get("versionId"));
			const status = {
				state: "PUBLISHED",
				testState: "TESTED",
				lastTrialId: saved.trialId,
				needsExpectation: false,
				removed: false,
				workflow: { kind: "STANDARD", itemKind: "scm.pull_request" },
			};
			const candidate = {
				...practice.currentVersion,
				id: saved.versionId,
				number: saved.versionNumber,
				definition: saved.definition,
				status,
			};
			return HttpResponse.json({
				practiceSlug: saved.slug,
				practiceState: saved.state,
				expectedVersionId: saved.expectedVersionId,
				current: draft
					? undefined
					: { ...practice.currentVersion, status: { ...status, state: "IN_USE" } },
				candidate: writes.length === 0 ? candidate : undefined,
				choices: [],
				changedFields: [{ field: "CRITERIA", after: saved.definition.criteria }],
				targets: [],
			});
		}),
		http.post("*/workspaces/acme/practices/explain-the-change/use", async ({ request }) => {
			writes.push(await request.json());
			return HttpResponse.json([practice]);
		}),
		http.delete("*/workspaces/acme/practice-drafts/proposals/:versionId", ({ params }) => {
			writes.push({ dismissed: params.versionId });
			return new HttpResponse(null, { status: 204 });
		}),
		http.delete("*/workspaces/acme/practice-drafts/explain-the-change", ({ request }) => {
			writes.push({ deleted: practice.slug, tag: request.headers.get("If-Match") });
			cases.length = 0;
			return new HttpResponse(null, { status: 204 });
		}),
		...practicesHandlers(cases),
		...practiceSetupHandlers(),
	);
	return { requests, writes, practice };
}

const trialId = "30daf33b-dbae-43eb-8e7c-58a48bd42bdf";
const trialPath = `*/workspaces/acme/practice-trials/${trialId}`;
it("shows the latest answer when the reviewer can read it", async () => {
	setup({ ...proposal, trialState: "ANSWERED", trialId });
	server.use(
		http.get(trialPath, () =>
			HttpResponse.json({
				id: trialId,
				status: "COMPLETE",
				practiceVersionId: "505",
				practiceVersionNumber: 5,
				practiceSlug: proposal.slug,
				currentVersion: false,
				practiceState: "ACTIVE",
				itemId: "1",
				createdAt: "2026-10-01T10:00:00Z",
				outcomeRemoved: false,
				outcome: {
					outcome: "MET",
					summary: "The risk is clear.",
					explanation: "It identifies what can break.",
					problems: [],
					citations: [],
					notRead: "Images were not read.",
				},
			}),
		),
	);

	renderRouteAt(`${versions}?version=505`);
	await screen.findByText("Latest test · Met", {}, ROUTE_RENDER_WAIT);
	screen.getByText("Images were not read.");
});
it("explains why the latest answer is unavailable when repository access ends", async () => {
	setup({ ...proposal, trialState: "ANSWERED", trialId });
	server.use(http.get(trialPath, () => HttpResponse.json({ status: 404 }, { status: 404 })));
	renderRouteAt(`${versions}?version=505`);
	await screen.findByText(
		"You need access to the repository to see the test result.",
		{},
		ROUTE_RENDER_WAIT,
	);
	expect(screen.queryByText("The risk is clear.")).toBeNull();
});
it.each([
	{ saved: savedDraft, current: 5 },
	{ saved: proposal, current: 1 },
	{ saved: proposal, current: 6 },
])(
	"opens the selected version and pins it to version $current before use",
	async ({ saved, current }) => {
		const { requests, writes } = setup(saved, current);
		renderRouteAt(path);
		fireEvent.click(
			await screen.findByRole("link", { name: "Compare version 5" }, ROUTE_RENDER_WAIT),
		);
		const use = await screen.findByRole("button", { name: "Use this version" }, ROUTE_RENDER_WAIT);
		expect(requests).toContain("505");
		expect(writes).toStrictEqual([]);
		expect(screen.queryByRole("button", { name: "Dismiss version" }) !== null).toBe(
			saved.state !== "DRAFT",
		);
		fireEvent.click(use);
		await waitFor(() =>
			expect(writes).toStrictEqual([
				{
					targets: [
						{
							practiceSlug: saved.slug,
							versionId: saved.versionId,
							expectedVersionId: saved.expectedVersionId,
						},
					],
				},
			]),
		);
	},
);

it("keeps a refused proposal open and dismisses it without changing the practice on retry", async () => {
	const { writes } = setup(proposal);
	const message = "Only a proposal for a practice in use can be dismissed.";
	server.use(
		http.delete(
			"*/workspaces/acme/practice-drafts/proposals/505",
			() =>
				HttpResponse.json(
					{ status: 400, detail: message },
					{ status: 400, headers: { "Content-Type": "application/problem+json" } },
				),
			{ once: true },
		),
	);
	renderRouteAt(`${versions}?version=505`);
	const dismiss = await screen.findByRole("button", { name: "Dismiss version" }, ROUTE_RENDER_WAIT);
	fireEvent.click(dismiss);
	await screen.findByText(message, {}, ROUTE_RENDER_WAIT);
	expect(writes).toStrictEqual([]);
	fireEvent.click(dismiss);
	await waitFor(() => expect(writes).toStrictEqual([{ dismissed: "505" }]));
	await waitFor(() => expect(screen.queryByRole("button", { name: "Dismiss version" })).toBeNull());
});

async function answerDelete(button: "Cancel" | "Delete draft") {
	const trigger = await screen.findByRole("button", { name: "Delete draft" }, ROUTE_RENDER_WAIT);
	trigger.focus();
	fireEvent.click(trigger);
	const dialog = await screen.findByRole("alertdialog");
	fireEvent.click(within(dialog).getByRole("button", { name: button }));
	await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
}

it("deletes a draft only after confirmation and rereads the workspace groups", async () => {
	const { writes } = setup(savedDraft);
	const groups = vi.fn(() => HttpResponse.json([]));
	server.use(http.get("*/workspaces/acme/practice-groups", groups));
	renderRouteAt(manage);
	await answerDelete("Cancel");
	expect(writes).toStrictEqual([]);
	expect(groups).not.toHaveBeenCalled();
	await answerDelete("Delete draft");
	await waitFor(() => expect(groups.mock.calls.length).toBeGreaterThan(0), ROUTE_RENDER_WAIT);
	expect(writes).toStrictEqual([{ deleted: proposal.slug, tag: savedDraft.etag }]);
});

it("requires a second confirmation after a draft changes", async () => {
	const { practice, writes } = setup(savedDraft);
	const tags: (string | null)[] = [];
	server.use(
		http.delete(
			"*/workspaces/acme/practice-drafts/explain-the-change",
			({ request }) => {
				tags.push(request.headers.get("If-Match"));
				practice.etag = '"second"';
				return HttpResponse.json({ status: 412 }, { status: 412 });
			},
			{ once: true },
		),
	);
	const client = renderRouteAt(manage);
	await answerDelete("Delete draft");
	await waitFor(() => expect(client.isMutating()).toBe(0));
	expect(tags).toStrictEqual([savedDraft.etag]);
	expect(writes).toStrictEqual([]);
	await answerDelete("Delete draft");
	await waitFor(() => expect(writes).toStrictEqual([{ deleted: proposal.slug, tag: '"second"' }]));
});
