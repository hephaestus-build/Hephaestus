import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { releaseProposal } from "@/areas/learning/catalog/adoption/admin/fixtures";
import { removedPackage } from "@/domain/learning/practice-package-fixtures";
import { currentDefinition } from "@/domain/learning/practice-definition";

import {
	getPracticeDefinitionOptionsQueryKey,
	getPracticeQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { getPractice } from "@/api/sdk.gen";
import type { PracticeReleaseProposal, UpdatePracticeRequest } from "@/api/types.gen";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import type { Wire } from "@/lib/dates";
import { stringifySearch } from "@/lib/router-search";
import { definitionOf } from "@/mocks/fixtures/practice";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { holdReadRetry } from "@/test/read-retry";
import {
	ROUTE_RENDER_WAIT,
	renderRouteAtWithRouter,
	renderRouteAt,
	loadRouteCode,
} from "@/test/router-harness";

import {
	practiceSetupHandlers,
	practicesHandlers,
	wireGroup,
	wirePractice,
} from "./-practice-server";

async function saveOverNewerVersion() {
	fireEvent.change(await screen.findByRole("textbox", { name: /Name/u }, ROUTE_RENDER_WAIT), {
		target: { value: "My name" },
	});
	fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
	return within(screen.getByRole("dialog")).findByRole("alert", {}, ROUTE_RENDER_WAIT);
}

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
		...releaseProposal(),
		packageChanges: removedPackage,
		practiceSlug: "explain-the-change",
		currentVersionId: "803",
		base: offered,
		current: ours,
		offered,
		offeredDigest: "sha256:offered",
		etag: "reset-basis",
		fields: [
			{
				field: "CRITERIA",
				changedLocally: true,
				suggestion: "CURRENT",
				offeredChanged: false,
				conflict: false,
			},
		],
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
			http.post("*/workspaces/:workspaceSlug/practices/releases/:slug/preview", () =>
				HttpResponse.json(proposal),
			),
			http.delete(
				"*/workspaces/:workspaceSlug/practices/:practiceSlug/catalog-customization",
				({ request }) => {
					expect(new URL(request.url).searchParams.get("expectedVersionId")).toBe("803");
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
		const criteria = await within(dialog).findByRole("group", { name: "Review criteria" });
		within(dialog).getByText("Resetting removes the workflow package from this practice");
		within(dialog).getByText("prompts/check.md");
		expect(within(criteria).getByText("Yours").nextElementSibling?.textContent).toBe(
			"Our criteria",
		);
		expect(within(criteria).getByText("Catalog").nextElementSibling?.textContent).toBe(
			"New catalog criteria",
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
			http.post(
				"*/workspaces/:workspaceSlug/practices/releases/:slug/preview",
				() => HttpResponse.json(proposal),
				{ once: true },
			),
			http.post("*/workspaces/:workspaceSlug/practices/releases/:slug/preview", () =>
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

	it("seeds an open drawer from the destination workspace for the same slug", async () => {
		const other = wirePractice({
			slug: practice.slug,
			definition: definitionOf({ name: "Another workspace" }),
			groupSlug: practice.groupSlug,
		});
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem("acme"), workspaceListItem("other")]),
			),
			http.get(`*/workspaces/other/practices/${practice.slug}`, () => HttpResponse.json(other)),
		);
		const { router } = renderRouteAtWithRouter(at("practice-edit", practice.slug));
		await screen.findByDisplayValue(currentDefinition(practice).name, {}, ROUTE_RENDER_WAIT);
		const change = async (workspaceSlug: string) => {
			await act(async () => {
				await router.navigate({
					to: "/w/$workspaceSlug/admin/practices",
					params: { workspaceSlug },
					search: detailSearch({ kind: "practice-edit", id: practice.slug }),
				});
			});
		};
		await change("other");
		await screen.findByDisplayValue("Another workspace", {}, ROUTE_RENDER_WAIT);
		await change("acme");
		expect(screen.getByRole("textbox", { name: /Name/u })).toHaveProperty(
			"value",
			currentDefinition(practice).name,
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
		const client = renderRouteAt(at("practice-edit", practice.slug));
		fireEvent.click(await screen.findByRole("radio", { name: /^People/u }, ROUTE_RENDER_WAIT));
		server.use(...practicesHandlers([{ ...practice, groupSlug: "testing" }]));
		await act(async () => {
			await client.refetchQueries({
				queryKey: getPracticeQueryKey({
					path: { workspaceSlug: "acme", practiceSlug: practice.slug },
				}),
			});
		});
		fireEvent.change(screen.getByRole("textbox", { name: /Why do people review it/u }), {
			target: { value: "Discussed off the work." },
		});
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await waitFor(() => expect(body).toBeDefined(), ROUTE_RENDER_WAIT);
		expect(body).toStrictEqual({
			expectedVersionId: "701",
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

	/** Someone else saves the practice first, so the server refuses the save that is under way. */
	function refuseStaleSave() {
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

		return { moved };
	}

	it("refuses a stale save without a new version, keeps the draft, and loads the newest on request", async () => {
		const { moved } = refuseStaleSave();
		renderRouteAt(at("practice-edit", practice.slug));
		const conflict = await saveOverNewerVersion();
		expect(conflict.textContent).toContain("Someone saved a newer version");
		screen.getByDisplayValue("My name");
		expect(moved).not.toHaveBeenCalled();

		fireEvent.click(
			await within(conflict).findByRole("button", { name: "Load version 2" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByDisplayValue("Their name");
		expect(within(screen.getByRole("dialog")).queryByRole("alert")).toBeNull();
	});

	it("opens the newest version without the old refusal after the editor was closed", async () => {
		refuseStaleSave();
		const { router } = renderRouteAtWithRouter(at("practice-edit", practice.slug));
		await saveOverNewerVersion();

		fireEvent.keyDown(document.body, { key: "Escape" });
		fireEvent.click(await screen.findByRole("button", { name: "Discard changes" }));
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull(), ROUTE_RENDER_WAIT);
		await act(async () => {
			await router.navigate({
				to: "/w/$workspaceSlug/admin/practices",
				params: { workspaceSlug: "acme" },
				search: detailSearch({ kind: "practice-edit", id: practice.slug }),
			});
		});

		await screen.findByDisplayValue("Their name", {}, ROUTE_RENDER_WAIT);
		expect(within(screen.getByRole("dialog")).queryByRole("alert")).toBeNull();
	});
});
