import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { currentDefinition } from "@/areas/practices/admin/practices/practice-definition-fields";

import {
	getPracticeDefinitionOptionsQueryKey,
	getPracticeQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { getPractice } from "@/api/sdk.gen";
import type { PracticeReleaseProposal, UpdatePracticeRequest } from "@/api/types.gen";
import { definitionOf } from "@/areas/practices/admin/practice-editor/fixtures";
import { detailSearch } from "@/components/layout/detail-drawer/detail-stack";
import type { Wire } from "@/lib/dates";
import { problemType } from "@/lib/problem-detail";
import { stringifySearch } from "@/lib/router-search";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { holdReadRetry } from "@/test/read-retry";
import { ROUTE_RENDER_WAIT, renderRouteAt, loadRouteCode } from "@/test/router-harness";

import {
	practiceSetupHandlers,
	practicesHandlers,
	wireGroup,
	wirePractice,
} from "./-practice-server";

beforeAll(async () => loadRouteCode("/w/acme/admin/practices"), ROUTE_RENDER_WAIT.timeout);

const at = (kind: "practice" | "practice-edit", id: string) =>
	`/w/acme/admin/practices${stringifySearch(detailSearch({ kind, id }))}`;

beforeEach(() => {
	server.use(...practiceSetupHandlers());
});

it("keeps the editor Retry focused through a refusal until the options read ends", async () => {
	const slug = "explain-the-change";
	server.use(
		...practicesHandlers([
			wirePractice({
				slug,
				definition: definitionOf({ name: "Explain the change" }),
			}),
		]),
	);
	const client = renderRouteAt(at("practice-edit", slug));
	const dialog = await screen.findByRole("dialog", {}, ROUTE_RENDER_WAIT);
	await within(dialog).findByRole("textbox", { name: /^Name/u });
	const practiceRead = holdReadRetry(`*/workspaces/acme/practices/${slug}`, () =>
		HttpResponse.json({ status: 403 }, { status: 403 }),
	);
	const optionsRead = holdReadRetry("*/workspaces/acme/practices/definition-options", () =>
		HttpResponse.json({ status: 503 }, { status: 503 }),
	);
	const practiceKey = getPracticeQueryKey({ path: { workspaceSlug: "acme", practiceSlug: slug } });
	const optionsKey = getPracticeDefinitionOptionsQueryKey({ path: { workspaceSlug: "acme" } });
	await act(async () => {
		await Promise.all([
			client.refetchQueries({ queryKey: practiceKey, exact: true }),
			client.refetchQueries({ queryKey: optionsKey, exact: true }),
		]);
	});
	const retry = await within(dialog).findByRole("button", { name: "Retry" });
	try {
		retry.focus();
		await userEvent.keyboard("{Enter}");
		await waitFor(() => expect(optionsRead.readCount()).toBe(2));
		practiceRead.finish();
		await waitFor(() => expect(client.getQueryState(practiceKey)?.fetchStatus).toBe("idle"));
		await within(dialog).findByText(/Ask a workspace admin or instance admin for access/u);
		expect(retry.isConnected).toBe(true);
		expect(document.activeElement).toBe(retry);
		expect(retry.getAttribute("aria-disabled")).toBe("true");
	} finally {
		practiceRead.finish();
		optionsRead.finish();
	}
	await waitFor(() => expect(retry.isConnected).toBe(false));
	expect(within(dialog).queryByRole("textbox", { name: /^Name/u })).toBeNull();
});

it("keeps the practice Retry focused when one read is refused", async () => {
	const practice = holdReadRetry("*/workspaces/acme/practices/explain-the-change", () =>
		HttpResponse.json({ status: 403 }, { status: 403 }),
	);
	const options = holdReadRetry("*/workspaces/acme/practices/definition-options", () =>
		HttpResponse.json({ status: 503 }, { status: 503 }),
	);
	const client = renderRouteAt(at("practice", "explain-the-change"));
	const key = getPracticeDefinitionOptionsQueryKey({ path: { workspaceSlug: "acme" } });
	const drawer = await screen.findByRole("dialog", {}, ROUTE_RENDER_WAIT);
	const retry = await within(drawer).findByRole("button", { name: "Retry" });
	try {
		await waitFor(() => expect(client.getQueryState(key)?.status).toBe("error"));
		retry.focus();
		await userEvent.keyboard("{Enter}");
		await waitFor(() => expect(practice.readCount()).toBe(2));
		await waitFor(() => expect(options.readCount()).toBe(2));
		practice.finish();
		await within(drawer).findByText("You do not have access to this practice");
		expect(retry.isConnected).toBe(true);
		expect(document.activeElement).toBe(retry);
		expect(retry.getAttribute("aria-disabled")).toBe("true");
		expect(within(drawer).getByRole("button", { name: "Retrying…" })).toBe(retry);
	} finally {
		practice.finish();
		options.finish();
	}
	await waitFor(() => expect(retry.isConnected).toBe(false));
});

describe("resetting a practice to the catalog after declining its update", () => {
	const ours = definitionOf({ name: "Explain the change", criteria: "Our criteria" });
	const offered = { ...ours, criteria: "New catalog criteria" };
	const declined = wirePractice({
		slug: "explain-the-change",
		definition: ours,
		versionId: "803",
		versionNumber: 3,
		catalogOrigin: {
			catalogSlug: "explain-the-change",
			state: "EDITED_HERE",
			localEdits: ["CRITERIA"],
			offeredDigest: "sha256:offered",
		},
	});
	const proposal: Wire<PracticeReleaseProposal> = {
		practiceSlug: "explain-the-change",
		currentVersionId: "803",
		base: offered,
		current: ours,
		offered,
		offeredDigest: "sha256:offered",
		etag: "reset-basis",
		fields: [{ field: "CRITERIA", changedLocally: true, offeredChanged: false, conflict: false }],
	};

	it("shows the concrete difference, then saves the catalog's version as a new version", async () => {
		const seenIfMatch = vi.fn<(tag: string | null) => void>();
		const reset = wirePractice({
			slug: "explain-the-change",
			definition: offered,
			versionId: "804",
			versionNumber: 4,
			catalogOrigin: { ...declined.catalogOrigin, state: "FROM_HEPHAESTUS", localEdits: [] },
		});
		server.use(
			...practicesHandlers([declined]),
			http.get("*/workspaces/:workspaceSlug/practices/releases/:slug", () =>
				HttpResponse.json(proposal),
			),
			http.delete(
				"*/workspaces/:workspaceSlug/practices/:practiceSlug/catalog-customization",
				({ request }) => {
					seenIfMatch(request.headers.get("If-Match"));
					server.use(...practicesHandlers([reset]));
					return HttpResponse.json(reset);
				},
			),
		);

		renderRouteAt(at("practice", "explain-the-change"));
		fireEvent.click(
			await screen.findByRole("button", { name: "Reset to catalog" }, ROUTE_RENDER_WAIT),
		);

		const dialog = await screen.findByRole("alertdialog", {
			name: "Reset “Explain the change” to the catalog?",
		});
		const criteria = await within(dialog).findByRole("rowheader", { name: "Review criteria" });
		expect(criteria.closest("tr")?.textContent).toBe(
			"Review criteriaOur criteriaNew catalog criteria",
		);
		within(dialog).getByText(/saved as a new version/u);
		expect(seenIfMatch).not.toHaveBeenCalled();

		fireEvent.click(within(dialog).getByRole("button", { name: "Reset to catalog" }));

		await waitFor(() => expect(seenIfMatch).toHaveBeenCalledWith('"reset-basis"'));
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull(), ROUTE_RENDER_WAIT);
		const panel = await screen.findByRole("dialog", { name: /Explain the change/u });
		await within(panel).findByText("Version 4", {}, ROUTE_RENDER_WAIT);
		await within(panel).findByText("Same as the catalog");
		expect(screen.queryByRole("button", { name: "Reset to catalog" })).toBeNull();
	});

	it("keeps the practice and shows the new comparison when the offer changed meanwhile", async () => {
		server.use(
			...practicesHandlers([declined]),
			http.get(
				"*/workspaces/:workspaceSlug/practices/releases/:slug",
				() => HttpResponse.json(proposal),
				{ once: true },
			),
			http.get("*/workspaces/:workspaceSlug/practices/releases/:slug", () =>
				HttpResponse.json({
					...proposal,
					offered: { ...offered, criteria: "Newer catalog criteria" },
					etag: "newer-basis",
				}),
			),
			http.delete("*/workspaces/:workspaceSlug/practices/:practiceSlug/catalog-customization", () =>
				HttpResponse.json(
					{ title: "Practice release changed", status: 412, detail: "The offer changed." },
					{ status: 412 },
				),
			),
		);

		renderRouteAt(at("practice", "explain-the-change"));
		fireEvent.click(
			await screen.findByRole("button", { name: "Reset to catalog" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("alertdialog");
		fireEvent.click(await within(dialog).findByRole("button", { name: "Reset to catalog" }));

		const refused = await within(dialog).findByRole("alert", {}, ROUTE_RENDER_WAIT);
		expect(refused.textContent).toContain("Nothing was reset.");
		await within(dialog).findByText("Newer catalog criteria");
		screen.getByText("Version 3");
	});
});

describe("editing a workspace practice", () => {
	const practice = wirePractice({
		slug: "keep-the-change-reviewable",
		definition: definitionOf(),
		groupSlug: "review-ready-work",
		versionId: "701",
	});

	beforeEach(() => {
		server.use(
			http.get("*/workspaces/:workspaceSlug/practice-groups", () =>
				HttpResponse.json([
					wireGroup("review-ready-work", "Review-ready work"),
					wireGroup("testing", "Testing what changed", { position: 1 }),
				]),
			),
			...practicesHandlers([practice]),
		);
	});

	const renamed = { ...currentDefinition(practice), name: "Keep each change reviewable" };
	const revised = wirePractice({
		slug: practice.slug,
		definition: renamed,
		groupSlug: "testing",
		position: 2,
		versionId: "702",
		versionNumber: 2,
	});
	const missingGroup = "The selected practice group no longer exists.";

	function mockSave() {
		let persisted = practice;
		let destinationExists = true;
		server.use(
			http.get(`*/workspaces/:workspaceSlug/practices/${practice.slug}`, () =>
				HttpResponse.json(persisted),
			),
			http.patch<Record<string, string>, UpdatePracticeRequest>(
				"*/workspaces/:workspaceSlug/practices/:practiceSlug",
				async ({ request }) => {
					await expect(request.json()).resolves.toStrictEqual({
						expectedVersionId: "701",
						definition: renamed,
						placement: { groupSlug: "testing" },
					});
					if (!destinationExists) {
						return HttpResponse.json(
							{ title: "Not Found", status: 404, detail: missingGroup },
							{ status: 404 },
						);
					}
					persisted = revised;
					return HttpResponse.json(persisted);
				},
			),
		);
		return () => {
			destinationExists = false;
		};
	}

	async function editNameAndGroup() {
		renderRouteAt(at("practice-edit", practice.slug));
		fireEvent.change(await screen.findByRole("textbox", { name: /Name/u }, ROUTE_RENDER_WAIT), {
			target: { value: renamed.name },
		});
		await userEvent.click(screen.getByRole("combobox", { name: "Practice group" }));
		await userEvent.click(await screen.findByRole("option", { name: "Testing what changed" }));
	}

	async function persistedValues() {
		const { data } = await getPractice({
			path: { workspaceSlug: "acme", practiceSlug: practice.slug },
			throwOnError: true,
		});
		return {
			name: currentDefinition(data).name,
			versionId: data.currentVersion.id,
			groupSlug: data.groupSlug,
			position: data.position,
		};
	}

	it("saves the edited definition and group together", async () => {
		mockSave();
		await editNameAndGroup();
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));

		await waitFor(
			() => expect(screen.queryByRole("button", { name: "Save changes" })).toBeNull(),
			ROUTE_RENDER_WAIT,
		);
		await expect(persistedValues()).resolves.toStrictEqual({
			name: renamed.name,
			versionId: revised.currentVersion.id,
			groupSlug: revised.groupSlug,
			position: revised.position,
		});
	});

	it("keeps the saved definition and placement when the selected group disappears", async () => {
		const deleteDestination = mockSave();
		await editNameAndGroup();
		deleteDestination();
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));

		await screen.findByText(missingGroup, {}, ROUTE_RENDER_WAIT);
		expect(screen.getByRole("textbox", { name: /Name/u })).toHaveProperty("value", renamed.name);
		await expect(persistedValues()).resolves.toStrictEqual({
			name: currentDefinition(practice).name,
			versionId: practice.currentVersion.id,
			groupSlug: practice.groupSlug,
			position: practice.position,
		});
	});

	it("submits a human reason without a code and displays the saved server definition", async () => {
		const savedDefinition = definitionOf({
			reviewedBy: {
				by: "PEOPLE",
				humanReason: { code: "SERVER_REASON", description: "Discussed off the work." },
				limits: [],
			},
			// People reviewing the practice keeps its read sources, unused.
			reads: currentDefinition(practice).reads,
		});
		const saved = wirePractice({
			slug: practice.slug,
			definition: savedDefinition,
			groupSlug: practice.groupSlug,
			versionId: "702",
			versionNumber: 2,
		});
		let body: unknown;
		server.use(
			http.patch("*/workspaces/:workspaceSlug/practices/:practiceSlug", async ({ request }) => {
				body = await request.json();
				server.use(...practicesHandlers([saved]));
				return HttpResponse.json(saved);
			}),
		);
		renderRouteAt(at("practice-edit", practice.slug));
		fireEvent.click(await screen.findByRole("radio", { name: /^People/u }, ROUTE_RENDER_WAIT));
		fireEvent.change(screen.getByRole("textbox", { name: /Why do people review it/u }), {
			target: { value: "Discussed off the work." },
		});
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await waitFor(() => expect(body).toBeDefined(), ROUTE_RENDER_WAIT);
		expect(body).toStrictEqual({
			expectedVersionId: "701",
			placement: { groupSlug: practice.groupSlug },
			definition: {
				...savedDefinition,
				reviewedBy: {
					by: "PEOPLE",
					humanReason: { description: "Discussed off the work." },
					limits: [],
				},
			},
		});
		await userEvent.click(
			await screen.findByRole("link", { name: savedDefinition.name }, ROUTE_RENDER_WAIT),
		);
		await screen.findAllByText("Discussed off the work.", {}, ROUTE_RENDER_WAIT);
	});

	it("refuses a stale save without a new version, keeps the draft, and loads the newest on request", async () => {
		const newer = {
			...practice,
			currentVersion: {
				...practice.currentVersion,
				id: "702",
				number: 2,
				definition: { ...currentDefinition(practice), name: "Their name" },
			},
		};
		const moved = vi.fn();
		server.use(
			http.patch("*/workspaces/:workspaceSlug/practices/:practiceSlug", () => {
				server.use(...practicesHandlers([newer]));
				return HttpResponse.json(
					{ title: "Practice version changed", status: 409, detail: "A newer version exists." },
					{ status: 409 },
				);
			}),
			http.put("*/workspaces/:workspaceSlug/practices/:practiceSlug/group", () => {
				moved();
				return HttpResponse.json([]);
			}),
		);

		renderRouteAt(at("practice-edit", practice.slug));
		fireEvent.change(await screen.findByRole("textbox", { name: /Name/u }, ROUTE_RENDER_WAIT), {
			target: { value: "My name" },
		});
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));

		const conflict = await within(screen.getByRole("dialog")).findByRole(
			"alert",
			{},
			ROUTE_RENDER_WAIT,
		);
		expect(conflict.textContent).toContain("Someone saved a newer version");
		screen.getByDisplayValue("My name");
		expect(moved).not.toHaveBeenCalled();

		fireEvent.click(
			await within(conflict).findByRole("button", { name: "Load version 2" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByDisplayValue("Their name");
		expect(within(screen.getByRole("dialog")).queryByRole("alert")).toBeNull();
	});
});

describe("a practice edited in the practice repository", () => {
	const definition = definitionOf({ name: "Explain the change" });
	const sourceCommit = "4f2a9c1e8b7d6a5f4e3d2c1b0a9f8e7d6c5b4a39";
	const inRepository = wirePractice({
		slug: "explain-the-change",
		definition,
		editedIn: "REPOSITORY",
		sourceCommit,
	});
	// Edit in Hephaestus keeps the current version, so only where it is edited changes.
	const editable = wirePractice({ slug: "explain-the-change", definition, sourceCommit });
	const editedInUrl =
		"*/workspaces/:workspaceSlug/practice-repository/practices/:practiceSlug/edited-in";

	beforeEach(() => {
		server.use(
			...practicesHandlers([inRepository]),
			http.get("*/workspaces/:workspaceSlug/practice-repository", () =>
				HttpResponse.json({
					repositoryItemId: "7",
					nameWithOwner: "acme/practices",
					defaultBranch: "main",
					directory: ".hephaestus/practices",
				}),
			),
		);
	});

	it("keeps an open draft to copy when another admin moves the practice there meanwhile", async () => {
		let saves = 0;
		const savedHere = wirePractice({
			slug: "explain-the-change",
			definition: definitionOf({ name: "My name" }),
			versionId: "702",
			versionNumber: 2,
		});
		server.use(
			...practicesHandlers([editable]),
			// The first save finds the practice moved; a save after Edit in Hephaestus goes through.
			http.patch(
				"*/workspaces/:workspaceSlug/practices/:practiceSlug",
				() => {
					saves += 1;
					server.use(...practicesHandlers([inRepository]));
					return HttpResponse.json(
						{
							title: "Conflict",
							status: 409,
							detail: "This practice is edited in the practice repository.",
						},
						{ status: 409 },
					);
				},
				{ once: true },
			),
			http.patch("*/workspaces/:workspaceSlug/practices/:practiceSlug", () => {
				saves += 1;
				server.use(...practicesHandlers([savedHere]));
				return HttpResponse.json(savedHere);
			}),
			http.put(editedInUrl, () => {
				server.use(...practicesHandlers([editable]));
				return new HttpResponse(null, { status: 204 });
			}),
		);

		renderRouteAt(at("practice-edit", "explain-the-change"));
		fireEvent.change(await screen.findByRole("textbox", { name: /Name/u }, ROUTE_RENDER_WAIT), {
			target: { value: "My name" },
		});
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));

		// The refusal says why, and the draft stays on screen to copy from, with saving off.
		await screen.findByText("This practice is now edited in acme/practices", {}, ROUTE_RENDER_WAIT);
		expect(within(screen.getByRole("dialog")).getByRole("alert").textContent).toContain(
			"Nothing was saved",
		);
		screen.getByDisplayValue("My name");
		expect(screen.getByRole("button", { name: "Save changes" })).toHaveProperty("disabled", true);

		// Edit in Hephaestus keeps the version, so the same draft can be saved again.
		fireEvent.click(screen.getByRole("button", { name: "Edit in Hephaestus" }));
		const dialog = await screen.findByRole("alertdialog");
		fireEvent.click(within(dialog).getByRole("button", { name: "Edit in Hephaestus" }));
		await waitFor(
			async () =>
				expect(screen.queryByText("This practice is now edited in acme/practices")).toBeNull(),
			ROUTE_RENDER_WAIT,
		);
		screen.getByDisplayValue("My name");
		expect(screen.getByRole("button", { name: "Save changes" })).toHaveProperty("disabled", false);
		expect(screen.queryByText(/Someone saved a newer version/u)).toBeNull();

		// The save goes through and the level closes; opening the editor again starts clean.
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await waitFor(async () => expect(saves).toBe(2), ROUTE_RENDER_WAIT);
		await waitFor(
			async () => expect(screen.queryByRole("button", { name: "Save changes" })).toBeNull(),
			ROUTE_RENDER_WAIT,
		);
		fireEvent.click(await screen.findByRole("link", { name: "My name" }, ROUTE_RENDER_WAIT));
		fireEvent.click(await screen.findByRole("link", { name: "Edit practice" }, ROUTE_RENDER_WAIT));
		await screen.findByDisplayValue("My name", {}, ROUTE_RENDER_WAIT);
		expect(
			within(screen.getByRole("dialog", { name: "Edit practice" })).queryByRole("alert"),
		).toBeNull();
	});

	it("keeps an open draft to copy when a refresh shows the practice moved there, before any save", async () => {
		server.use(...practicesHandlers([editable]));

		const queryClient = renderRouteAt(at("practice-edit", "explain-the-change"));
		fireEvent.change(await screen.findByRole("textbox", { name: /Name/u }, ROUTE_RENDER_WAIT), {
			target: { value: "My name" },
		});
		server.use(...practicesHandlers([inRepository]));
		await queryClient.invalidateQueries();

		await screen.findByText("This practice is now edited in acme/practices", {}, ROUTE_RENDER_WAIT);
		expect(within(screen.getByRole("dialog")).getByRole("alert").textContent).not.toContain(
			"Nothing was saved",
		);
		screen.getByDisplayValue("My name");
		expect(screen.getByRole("button", { name: "Save changes" })).toHaveProperty("disabled", true);
	});

	it("shows it read-only, then makes it editable here after the admin confirms", async () => {
		const sent: { practiceSlug: unknown; body: unknown }[] = [];
		const answer = deferred();
		server.use(
			http.put(editedInUrl, async ({ params, request }) => {
				sent.push({ practiceSlug: params.practiceSlug, body: await request.json() });
				await answer.promise;
				server.use(...practicesHandlers([editable]));
				return new HttpResponse(null, { status: 204 });
			}),
		);

		renderRouteAt(at("practice", "explain-the-change"));
		await screen.findByText("Edited in acme/practices", {}, ROUTE_RENDER_WAIT);
		screen.getByText("4f2a9c1");
		expect(screen.queryByRole("link", { name: "Edit practice" })).toBeNull();

		fireEvent.click(screen.getByRole("button", { name: "Edit in Hephaestus" }));
		const dialog = await screen.findByRole("alertdialog", {
			name: "Edit “Explain the change” in Hephaestus?",
		});
		expect(sent).toStrictEqual([]);
		fireEvent.click(within(dialog).getByRole("button", { name: "Edit in Hephaestus" }));

		await waitFor(
			() =>
				expect(sent).toStrictEqual([
					{ practiceSlug: "explain-the-change", body: { editedIn: "HEPHAESTUS" } },
				]),
			ROUTE_RENDER_WAIT,
		);
		// The request runs with the dialog open and busy, so the outcome cannot hide behind it.
		await within(dialog).findByRole("button", { name: "Making it editable…" });
		expect(within(dialog).getByRole("button", { name: "Cancel" })).toHaveProperty("disabled", true);
		answer.resolve();

		// The practice reloads as edited here, which closes the dialog onto the editor's link.
		const edit = await screen.findByRole("link", { name: "Edit practice" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("Edited in acme/practices")).toBeNull();
		// jest-dom's `toHaveFocus` is not registered in this project, so the focus is compared directly.
		await waitFor(async () => expect(document.activeElement).toBe(edit), ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("alertdialog")).toBeNull();
	});

	it("ends the request with the dialog, so a practice that moves back later does not reopen it", async () => {
		server.use(
			http.put(editedInUrl, () => {
				server.use(...practicesHandlers([editable]));
				return new HttpResponse(null, { status: 204 });
			}),
		);

		renderRouteAt(at("practice", "explain-the-change"));
		fireEvent.click(
			await screen.findByRole("button", { name: "Edit in Hephaestus" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("alertdialog");
		fireEvent.click(within(dialog).getByRole("button", { name: "Edit in Hephaestus" }));
		const edit = await screen.findByRole("link", { name: "Edit practice" }, ROUTE_RENDER_WAIT);
		await waitFor(async () => expect(document.activeElement).toBe(edit), ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("alertdialog")).toBeNull();

		// Someone moves it back to the repository; the reader closes the practice and opens it again.
		server.use(...practicesHandlers([inRepository]));
		fireEvent.keyDown(document.body, { key: "Escape" });
		await waitFor(async () => expect(screen.queryByRole("dialog")).toBeNull(), ROUTE_RENDER_WAIT);
		fireEvent.click(
			await screen.findByRole("link", { name: "Explain the change" }, ROUTE_RENDER_WAIT),
		);

		await screen.findByText("Edited in acme/practices", {}, ROUTE_RENDER_WAIT);
		// The same level as before, but the request ended: nothing reopens its confirmation.
		expect(screen.queryByRole("alertdialog")).toBeNull();
		screen.getByRole("button", { name: "Edit in Hephaestus" });
	});

	it("keeps a refusal in the dialog, in the server's words, and the practice read-only", async () => {
		let requests = 0;
		server.use(
			http.put(editedInUrl, () => {
				requests += 1;
				return HttpResponse.json(
					{
						title: "Conflict",
						status: 409,
						detail: "The practice repository is being read. Try again in a moment.",
					},
					{ status: 409 },
				);
			}),
		);

		renderRouteAt(at("practice", "explain-the-change"));
		fireEvent.click(
			await screen.findByRole("button", { name: "Edit in Hephaestus" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("alertdialog");
		fireEvent.click(within(dialog).getByRole("button", { name: "Edit in Hephaestus" }));

		const refusal = await within(dialog).findByRole("alert", {}, ROUTE_RENDER_WAIT);
		expect(refusal.textContent).toContain("We could not make it editable");
		expect(refusal.textContent).toContain(
			"The practice repository is being read. Try again in a moment.",
		);
		expect(requests).toBe(1);
		// The dialog stays, ready to try again, over a practice that is still read-only.
		within(dialog).getByRole("button", { name: "Edit in Hephaestus" });
		screen.getByText("Edited in acme/practices");
	});

	it("asks an admin who has not signed in recently to confirm access, and keeps it read-only", async () => {
		let requests = 0;
		server.use(
			http.put(editedInUrl, () => {
				requests += 1;
				return HttpResponse.json(
					{
						title: "Confirm access",
						status: 403,
						detail: "This action requires a recent sign-in. Sign in again to confirm access.",
						type: problemType("step-up-required"),
						maxAgeSeconds: 300,
					},
					{ status: 403 },
				);
			}),
		);

		renderRouteAt(at("practice", "explain-the-change"));
		fireEvent.click(
			await screen.findByRole("button", { name: "Edit in Hephaestus" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("alertdialog");
		fireEvent.click(within(dialog).getByRole("button", { name: "Edit in Hephaestus" }));

		await screen.findByRole("dialog", { name: "Confirm access" }, ROUTE_RENDER_WAIT);
		expect(requests).toBe(1);
		screen.getByText("Edited in acme/practices");
	});

	it("opens no editor for it, even from the editor's address", async () => {
		renderRouteAt(at("practice-edit", "explain-the-change"));
		await screen.findByText("Edited in acme/practices", {}, ROUTE_RENDER_WAIT);
		// The level names the practice and where it is edited, not an editor it does not have.
		screen.getByRole("heading", { name: "Explain the change" });
		expect(screen.queryByText(/Update this practice’s review rules/u)).toBeNull();
		expect(screen.queryByRole("button", { name: "Save changes" })).toBeNull();
		expect(screen.queryByRole("textbox", { name: /Name/u })).toBeNull();
	});

	it("opens the editor there after Edit in Hephaestus, with focus at its top", async () => {
		server.use(
			http.put(editedInUrl, () => {
				server.use(...practicesHandlers([editable]));
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt(at("practice-edit", "explain-the-change"));
		fireEvent.click(
			await screen.findByRole("button", { name: "Edit in Hephaestus" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("alertdialog");
		fireEvent.click(within(dialog).getByRole("button", { name: "Edit in Hephaestus" }));

		await screen.findByRole("button", { name: "Save changes" }, ROUTE_RENDER_WAIT);
		// The reload closes the dialog onto the editor's title, at the top of the form.
		const title = screen.getByRole("heading", { name: "Edit practice" });
		await waitFor(async () => expect(document.activeElement).toBe(title), ROUTE_RENDER_WAIT);
		// The change is announced in the toaster's polite region.
		await screen.findByText("You can edit this practice in Hephaestus again");
	});
});
