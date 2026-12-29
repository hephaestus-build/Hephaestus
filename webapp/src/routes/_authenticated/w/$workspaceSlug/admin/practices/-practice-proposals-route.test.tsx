import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, expect, it, vi } from "vitest";

import type { PracticeProposal } from "@/api/types.gen";
import { definitionOf } from "@/mocks/fixtures/practice";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

import { practiceSetupHandlers, practicesHandlers, wirePractice } from "./-practice-server";

const path = "/w/acme/admin/practices";
beforeAll(async () => loadRouteCode(path), ROUTE_RENDER_WAIT.timeout);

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

async function review(saved: PracticeProposal, versionNumber = 1) {
	const writes: unknown[] = [];
	const practice = wirePractice({ slug: saved.slug, definition: definitionOf(), versionNumber });
	const draft = saved.state === "DRAFT";
	server.use(
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/practice-drafts/proposals", () =>
			HttpResponse.json(writes.length > 0 ? [] : [saved]),
		),

		http.get("*/workspaces/acme/practices/explain-the-change/workflow", ({ request }) => {
			const status = {
				state: "PUBLISHED",
				testState: "TESTED",
				needsExpectation: false,
				removed: false,
				workflow: { kind: "STANDARD", itemKind: "scm.pull_request" },
			};
			const candidate = {
				...practice.currentVersion,
				id: new URL(request.url).searchParams.get("versionId"),
				number: saved.versionNumber,
				status,
			};
			return HttpResponse.json({
				practiceSlug: saved.slug,
				practiceState: saved.state,
				expectedVersionId: saved.expectedVersionId,
				current: draft
					? undefined
					: { ...practice.currentVersion, status: { ...status, state: "IN_USE" } },
				candidate,
				choices: [],
				changedFields: [],
				targets: [
					{
						practiceSlug: saved.slug,
						name: saved.definition.name,
						expectedVersionId: saved.expectedVersionId,
						after: candidate,
						testState: "TESTED",
						needsExpectation: false,
					},
				],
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
		http.delete("*/workspaces/acme/practice-drafts/explain-the-change", async () => {
			// The question closes and gives focus back before the draft and its button leave.
			await waitFor(() =>
				expect(document.activeElement).toBe(screen.getByRole("button", { name: "Deleting…" })),
			);
			writes.push({ deleted: "explain-the-change" });
			return new HttpResponse(null, { status: 204 });
		}),
		...practicesHandlers(draft ? [] : [practice]),
		...practiceSetupHandlers(),
	);
	renderRouteAt(path);
	if (!draft) {
		await screen.findByText("Version waiting for review", {}, ROUTE_RENDER_WAIT);
	}
	fireEvent.click(await screen.findByRole("button", { name: "Review drafts" }, ROUTE_RENDER_WAIT));
	if (versionNumber > saved.versionNumber) {
		fireEvent.click(await screen.findByText("Earlier versions", {}, ROUTE_RENDER_WAIT));
	}
	fireEvent.click(
		await screen.findByRole("button", { name: /Review version 5/u }, ROUTE_RENDER_WAIT),
	);
	await screen.findByText("Explain the risk.", {}, ROUTE_RENDER_WAIT);
	return writes;
}

it("puts the published version of a draft in use by ID", async () => {
	const writes = await review({ ...proposal, state: "DRAFT", expectedVersionId: "505" });
	screen.getByText("Nobody has tried this on real work yet.");
	expect(writes).toStrictEqual([]);
	fireEvent.click(await screen.findByRole("button", { name: "Use this version" }));
	await screen.findByText("No drafts to review.", {}, ROUTE_RENDER_WAIT);
	expect(writes).toStrictEqual([
		{ targets: [{ practiceSlug: proposal.slug, versionId: "505", expectedVersionId: "505" }] },
	]);
});

it("shows the outcome for the selected proposal and pins the version it replaces", async () => {
	server.use(
		http.get("*/workspaces/acme/practice-trials/latest", () =>
			HttpResponse.json({
				id: "latest",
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
	const writes = await review({ ...proposal, trialState: "ANSWERED", trialId: "latest" });
	await screen.findByText("Latest trial · Met", {}, ROUTE_RENDER_WAIT);
	screen.getByText("Images were not read.");
	screen.getByText(definitionOf().criteria);
	expect(writes).toStrictEqual([]);
	fireEvent.click(await screen.findByRole("button", { name: "Use this version" }));
	await screen.findByText("No drafts to review.", {}, ROUTE_RENDER_WAIT);
	expect(writes).toStrictEqual([
		{ targets: [{ practiceSlug: proposal.slug, versionId: "505", expectedVersionId: "501" }] },
	]);
});

it("says that the outcome needs access to the repository when the server refuses the trial", async () => {
	server.use(
		http.get("*/workspaces/acme/practice-trials/latest", () =>
			HttpResponse.json({ status: 404 }, { status: 404 }),
		),
	);
	await review({ ...proposal, trialState: "ANSWERED", trialId: "latest" });
	await screen.findByText(
		"Trial complete. You need access to the repository to see the outcome.",
		{},
		ROUTE_RENDER_WAIT,
	);
});

it("does not open a trial that gave no answer", async () => {
	let opened = 0;
	server.use(
		http.get("*/workspaces/acme/practice-trials/latest", () => {
			opened += 1;
			return HttpResponse.json({}, { status: 500 });
		}),
	);
	await review({ ...proposal, trialState: "NO_ANSWER", trialId: "latest" });
	screen.getByText("This was tried on real work, but no trial gave an answer.");
	// A read of the trial would start before this write and its new list.
	fireEvent.click(screen.getByRole("button", { name: "Dismiss" }));
	await screen.findByText("No drafts to review.", {}, ROUTE_RENDER_WAIT);
	expect(opened).toBe(0);
});

it("keeps a previously applied definition out of new proposals after a later edit", async () => {
	const writes = await review(proposal, 7);
	expect(screen.queryByText(/Saved change/u)).toBeNull();
	screen.getByText("This replaces the whole definition, including any newer edits.");
	fireEvent.click(await screen.findByRole("button", { name: "Use this version" }));
	await screen.findByText("No drafts to review.", {}, ROUTE_RENDER_WAIT);
	expect(writes).toStrictEqual([
		{ targets: [{ practiceSlug: proposal.slug, versionId: "505", expectedVersionId: "501" }] },
	]);
});

it("dismisses a proposal without changing the practice", async () => {
	const writes = await review(proposal);
	fireEvent.click(screen.getByRole("button", { name: "Dismiss" }));
	await screen.findByText("No drafts to review.", {}, ROUTE_RENDER_WAIT);
	expect(writes).toStrictEqual([{ dismissed: "505" }]);
});

it("says why a proposal was not dismissed and keeps it in the list", async () => {
	const writes = await review(proposal);
	server.use(
		http.delete("*/workspaces/acme/practice-drafts/proposals/505", () =>
			HttpResponse.json(
				{ status: 400, detail: "Only a proposal for a practice in use can be dismissed." },
				{ status: 400, headers: { "Content-Type": "application/problem+json" } },
			),
		),
	);
	fireEvent.click(screen.getByRole("button", { name: "Dismiss" }));
	await screen.findByText(
		"Only a proposal for a practice in use can be dismissed.",
		{},
		ROUTE_RENDER_WAIT,
	);
	screen.getByRole("button", { name: /version 5/u });
	expect(writes).toStrictEqual([]);
});

const savedDraft: PracticeProposal = { ...proposal, state: "DRAFT", expectedVersionId: "505" };

async function answerDelete(button: "Cancel" | "Delete draft") {
	const trigger = screen.getByRole("button", { name: "Delete draft" });
	trigger.focus();
	fireEvent.click(trigger);
	const dialog = await screen.findByRole("alertdialog");
	fireEvent.click(within(dialog).getByRole("button", { name: button }));
	await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
}

it("deletes a draft only after the admin confirms", async () => {
	const writes = await review(savedDraft);
	await answerDelete("Cancel");
	expect(writes).toStrictEqual([]);
	await answerDelete("Delete draft");
	await screen.findByText("No drafts to review.", {}, ROUTE_RENDER_WAIT);
	expect(writes).toStrictEqual([{ deleted: "explain-the-change" }]);
	expect(document.activeElement).toBe(screen.getByRole("button", { name: "Review drafts" }));
});

it("reads the groups again after deleting a draft", async () => {
	const writes = await review(savedDraft);
	const readGroups = vi.fn<(after: unknown[]) => void>();
	server.use(
		http.get("*/workspaces/acme/practice-groups", () => {
			readGroups([...writes]);
			return HttpResponse.json([]);
		}),
	);
	await answerDelete("Delete draft");
	await waitFor(() => expect(readGroups).toHaveBeenCalledWith([{ deleted: savedDraft.slug }]));
});

function changeDraftBeforeDelete() {
	const tags: (string | null)[] = [];
	const updated = {
		...savedDraft,
		etag: '"second"',
		versionNumber: 6,
		versionId: "506",
		expectedVersionId: "506",
	};
	server.use(
		http.get("*/workspaces/acme/practice-drafts/proposals", () =>
			HttpResponse.json(tags.length === 1 ? [updated] : []),
		),
		http.delete("*/workspaces/acme/practice-drafts/explain-the-change", ({ request }) => {
			tags.push(request.headers.get("If-Match"));
			return tags.length === 1
				? HttpResponse.json(
						{ status: 412 },
						{ status: 412, headers: { "Content-Type": "application/problem+json" } },
					)
				: new HttpResponse(null, { status: 204 });
		}),
	);
	return { tags, updated };
}

it("reads a changed draft again and waits for a new confirmation", async () => {
	await review(savedDraft);
	const { tags, updated } = changeDraftBeforeDelete();
	fireEvent.click(screen.getByRole("button", { name: "Delete draft" }));
	fireEvent.click(
		within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Delete draft" }),
	);
	const changed = await screen.findByRole(
		"alertdialog",
		{ name: "This draft changed" },
		ROUTE_RENDER_WAIT,
	);
	fireEvent.click(within(changed).getByRole("button", { name: "Close" }));
	fireEvent.click(
		await screen.findByRole("button", { name: /Review version 6/u }, ROUTE_RENDER_WAIT),
	);
	expect(tags).toStrictEqual([savedDraft.etag]);
	await answerDelete("Delete draft");
	await screen.findByText("No drafts to review.", {}, ROUTE_RENDER_WAIT);
	expect(tags).toStrictEqual([savedDraft.etag, updated.etag]);
});

it("says why a draft was not deleted and keeps it in the list", async () => {
	await review(savedDraft);
	server.use(
		http.delete("*/workspaces/acme/practice-drafts/explain-the-change", () =>
			HttpResponse.json(
				{ status: 409, detail: "This practice is in use." },
				{ status: 409, headers: { "Content-Type": "application/problem+json" } },
			),
		),
	);
	await answerDelete("Delete draft");
	await screen.findByText("This practice is in use.", {}, ROUTE_RENDER_WAIT);
	screen.getByRole("button", { name: /version 5/u });
});
