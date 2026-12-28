import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { delay, HttpResponse, http, type PathParams } from "msw";
import { beforeAll, assert, describe, expect, it } from "vitest";

import {
	getInstanceCatalogQueryKey,
	getInstanceDefinitionOptionsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type {
	CatalogGroup,
	CatalogPractice,
	CatalogPracticeInput,
	CatalogPracticeRelease,
} from "@/api/types.gen";
import {
	catalogGroup,
	catalogPractice,
	catalogPracticeDefinition,
	handOffWorkflow,
} from "@/areas/practices/admin/catalog/fixtures";
import { mockPracticeDefinitionOptions } from "@/mocks/fixtures/practice";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { precedes } from "@/test/dom";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
} from "@/test/router-harness";

beforeAll(
	async () => loadRouteCode("/admin/catalog", "/admin/catalog/manage", "/admin/people"),
	ROUTE_RENDER_WAIT.timeout,
);

const PRACTICE_PATH = "*/admin/practice-catalog/practices/:slug";

const packaging = catalogGroup({ slug: "packaging", name: "Packaging work" });
const delivery = catalogGroup({ slug: "delivery", position: 1, name: "Delivery" });

const definition = catalogPracticeDefinition({ criteria: "Our own criteria" });
const savedPractice = catalogPractice({ groupSlug: "packaging", definition });

const release: CatalogPracticeRelease = {
	currentVersionId: null,
	currentPackage: null,
	offeredPackage: null,
	eligibleWorkspaceCount: 0,
	practiceSlug: savedPractice.slug,
	base: { ...definition, criteria: "Earlier criteria" },
	current: definition,
	offered: { ...definition, criteria: "The definition Hephaestus ships now" },
	offeredDigest: "offered-digest",
	etag: "release-tag",
	fields: [
		{
			field: "CRITERIA",
			offeredChanged: true,
			changedLocally: true,
			suggestion: "CURRENT",
			conflict: true,
		},
	],
};

function mockCatalog({
	groups = [packaging],
	practices = [{ ...savedPractice, state: "UPDATE_WAITING", changeKind: "REVIEW" }],
}: { groups?: CatalogGroup[]; practices?: CatalogPractice[] } = {}) {
	const catalog = { groups, practices };
	server.use(
		http.get("*/admin/practice-catalog", () => HttpResponse.json(catalog)),
		http.get("*/admin/practice-catalog/definition-options", () =>
			HttpResponse.json(mockPracticeDefinitionOptions),
		),
	);
	return catalog;
}

function servePractice(practice: CatalogPractice) {
	server.use(http.get(PRACTICE_PATH, () => HttpResponse.json(practice)));
}

const outage = () => HttpResponse.json({ status: 503 }, { status: 503 });

describe("instance catalog routes", () => {
	it("leads pending updates to a focused review", async () => {
		mockCatalog();
		const { router } = renderRouteAtWithRouter("/admin/catalog?q=absent");

		const review = await screen.findByRole(
			"button",
			{ name: "1 update from Hephaestus" },
			ROUTE_RENDER_WAIT,
		);
		expect(review.getAttribute("aria-expanded")).toBe("false");
		fireEvent.click(review);
		await screen.findByRole("button", { name: "Show all entries" });
		expect(router.state.location.search.q).toBeUndefined();
	});

	it("opens the practice editor from the catalog", async () => {
		mockCatalog();
		renderRouteAt("/admin/catalog/manage");

		fireEvent.click(
			await screen.findByRole("link", { name: "Create practice" }, ROUTE_RENDER_WAIT),
		);

		await screen.findByRole("heading", { name: "Create practice" }, ROUTE_RENDER_WAIT);
	});

	it.each([
		["Create", "practice-new:draft"],
		["Edit", `practice-edit:${savedPractice.slug}`],
	])("keeps the %s drawer Retry in place until both reads settle", async (_mode, detail) => {
		const catalog = mockCatalog();
		servePractice(savedPractice);
		const { queryClient } = renderRouteAtWithRouter(`/admin/catalog?detail=${detail}`);
		const drawer = within(await screen.findByRole("dialog", undefined, ROUTE_RENDER_WAIT));
		await drawer.findByRole("textbox", { name: /Name/u });

		const catalogKey = getInstanceCatalogQueryKey();
		const definitionsKey = getInstanceDefinitionOptionsQueryKey();
		server.use(
			http.get("*/admin/practice-catalog", outage),
			http.get("*/admin/practice-catalog/definition-options", outage),
		);
		await act(async () => {
			await Promise.all([
				queryClient.invalidateQueries({ queryKey: catalogKey }),
				queryClient.invalidateQueries({ queryKey: definitionsKey }),
			]);
		});
		const retry = await drawer.findByRole("button", { name: "Retry" });
		const held = deferred<Response>();
		server.use(
			http.get("*/admin/practice-catalog", async () => held.promise),
			http.get("*/admin/practice-catalog/definition-options", () =>
				HttpResponse.json({ status: 403 }, { status: 403 }),
			),
		);
		const user = userEvent.setup();
		retry.focus();
		try {
			await user.keyboard("{Enter}");
			await waitFor(() => {
				expect(queryClient.getQueryState(definitionsKey)?.fetchStatus).toBe("idle");
				expect(queryClient.getQueryData(definitionsKey)).toBeUndefined();
				expect(queryClient.getQueryState(catalogKey)?.fetchStatus).toBe("fetching");
			});
			expect(retry.isConnected).toBe(true);
			expect(drawer.getByRole("button", { name: "Retrying…" })).toBe(retry);
			expect(document.activeElement).toBe(retry);
			expect(retry.getAttribute("aria-disabled")).toBe("true");
			drawer.getByText("We could not refresh the practice editor");
		} finally {
			held.resolve(HttpResponse.json(catalog));
		}

		await drawer.findByText(/You do not have access to/u);
		expect(retry.isConnected).toBe(false);
		expect(drawer.queryByRole("button", { name: /Retry/u })).toBeNull();
	});

	it("opens the group editor from the catalog", async () => {
		mockCatalog();
		renderRouteAt("/admin/catalog/manage");

		fireEvent.click(await screen.findByRole("link", { name: "Create group" }, ROUTE_RENDER_WAIT));

		await screen.findByRole("heading", { name: "Create group" }, ROUTE_RENDER_WAIT);
	});

	it("creates a practice with one definition and its group outside it", async () => {
		mockCatalog();
		let body: CatalogPracticeInput | undefined;
		server.use(
			http.post<PathParams, CatalogPracticeInput>(
				"*/admin/practice-catalog/practices",
				async ({ request }) => {
					body = await request.json();
					return HttpResponse.json(catalogPractice());
				},
			),
		);
		renderRouteAt("/admin/catalog?detail=practice-new:draft");

		fireEvent.change(await screen.findByRole("textbox", { name: /Name/u }, ROUTE_RENDER_WAIT), {
			target: { value: "Explain the change" },
		});
		fireEvent.change(screen.getByRole("textbox", { name: /^What to look for/u }), {
			target: { value: "The description says why the change is needed." },
		});
		const user = userEvent.setup();
		await user.click(screen.getByRole("button", { name: "Add condition" }));
		await user.click(screen.getByRole("combobox", { name: "Condition 1" }));
		await user.click(await screen.findByRole("option", { name: "A source is not empty" }));
		await user.click(screen.getByRole("combobox", { name: "Source 1" }));
		const sourceOptions = await screen.findByRole("listbox", { name: "Source 1" });
		expect(
			within(sourceOptions)
				.getAllByRole("option")
				.map((option) => option.textContent),
		).toStrictEqual([
			"Review threads",
			"Review decision bodies",
			"Inline review comments",
			"General review comments",
		]);
		await user.click(
			within(sourceOptions).getByRole("option", { name: "General review comments" }),
		);
		expect(screen.getByRole("combobox", { name: "Source 1" }).textContent).toContain(
			"General review comments",
		);
		fireEvent.change(screen.getByRole("textbox", { name: /^Otherwise/u }), {
			target: { value: "There are no review comments to check." },
		});
		fireEvent.click(screen.getByRole("button", { name: "Choose sources" }));
		fireEvent.click(
			within(
				screen.getByRole("radiogroup", { name: "How Pull request details is read" }),
			).getByRole("radio", { name: "Required" }),
		);
		fireEvent.click(screen.getByRole("button", { name: "Create practice" }));

		await waitFor(() => expect(body).toBeDefined());
		assert(body);
		expect(Object.keys(body).sort()).toStrictEqual([
			"definition",
			"groupSlug",
			"kind",
			"position",
			"slug",
			"workflow",
		]);
		expect(body.slug).toBe("explain-the-change");
		expect(body.position).toBeNull();
		expect(body.workflow).toBeNull();
		expect(body.definition).toMatchObject({
			name: "Explain the change",
			criteria: "The description says why the change is needed.",
		});
		expect(body.definition.appliesWhen).toStrictEqual({
			anyOf: [{ hasItems: "scm.general-review-comments" }],
			otherwise: "There are no review comments to check.",
		});
		expect(body.definition).not.toHaveProperty("groupSlug");
		expect(body.definition).not.toHaveProperty("kind");
	});

	it("saves an edit as one complete definition with the entry's tag", async () => {
		const visual = {
			svg: '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 640 320"><rect class="pv-fill-accent" width="10" height="10"/></svg>',
			alt: "One small square.",
		};
		const guided = catalogPractice({
			...savedPractice,
			definition: { ...definition, guidance: { ...definition.guidance, visual } },
		});
		mockCatalog({ practices: [guided] });
		servePractice(guided);
		let ifMatch: string | null = null;
		let body: CatalogPracticeInput | undefined;
		server.use(
			http.put<PathParams, CatalogPracticeInput>(PRACTICE_PATH, async ({ request }) => {
				ifMatch = request.headers.get("if-match");
				body = await request.json();
				return HttpResponse.json({ ...guided, etag: "tag-2" });
			}),
		);
		renderRouteAt("/admin/catalog?detail=practice-edit:describe-what-and-why");

		const name = await screen.findByRole("textbox", { name: /Name/u }, ROUTE_RENDER_WAIT);
		fireEvent.change(name, { target: { value: "Say what changed, and why" } });
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));

		await waitFor(() => expect(body).toBeDefined());
		expect(ifMatch).toBe('"tag-1"');
		expect(body).toStrictEqual({
			kind: guided.kind,
			workflow: null,
			groupSlug: "packaging",
			position: null,
			definition: { ...guided.definition, name: "Say what changed, and why" },
		});
	});

	it("reorders groups from the keyboard", async () => {
		mockCatalog({ groups: [packaging, delivery] });
		let body: unknown;
		server.use(
			http.patch("*/admin/practice-catalog/groups/reorder", async ({ request }) => {
				body = await request.json();
				return HttpResponse.json({
					groups: [
						{ ...delivery, position: 0 },
						{ ...packaging, position: 1 },
					],
					practices: [],
				});
			}),
		);
		renderRouteAt("/admin/catalog/manage");

		const handle = await screen.findByRole(
			"button",
			{ name: "Reorder Packaging work" },
			ROUTE_RENDER_WAIT,
		);
		handle.focus();
		const user = userEvent.setup();
		await user.keyboard("[Space][ArrowDown]");
		expect(precedes(screen.getByText("Delivery"), screen.getByText("Packaging work"))).toBe(true);
		expect(body).toBeUndefined();

		await waitFor(() => expect(document.activeElement).toBe(handle));
		await user.keyboard("[Space]");

		await waitFor(() => expect(body).toStrictEqual({ slugs: ["delivery", "packaging"] }));
	});

	it("keeps focus on a group's grip while its keyboard move saves", async () => {
		const catalog = mockCatalog({ groups: [packaging, delivery] });
		const reply = deferred();
		let body: unknown;
		server.use(
			http.patch("*/admin/practice-catalog/groups/reorder", async ({ request }) => {
				body = await request.json();
				await reply.promise;
				catalog.groups = [
					{ ...delivery, position: 0 },
					{ ...packaging, position: 1 },
				];
				return HttpResponse.json(catalog);
			}),
		);
		renderRouteAt("/admin/catalog/manage");

		const handle = await screen.findByRole(
			"button",
			{ name: "Reorder Packaging work" },
			ROUTE_RENDER_WAIT,
		);
		handle.focus();
		const user = userEvent.setup();
		await user.keyboard("[Space][ArrowDown][Space]");
		await waitFor(() => expect(body).toStrictEqual({ slugs: ["delivery", "packaging"] }));

		try {
			await waitFor(() => expect(handle.getAttribute("aria-disabled")).toBe("true"));
			expect(document.activeElement).toBe(handle);
		} finally {
			reply.resolve();
		}

		await waitFor(() => expect(handle.getAttribute("aria-disabled")).not.toBe("true"));
		expect(document.activeElement).toBe(handle);
	});

	it("keeps focus on a practice's grip while its keyboard move saves", async () => {
		const catalog = mockCatalog({
			groups: [packaging, delivery],
			practices: [savedPractice],
		});
		const reply = deferred();
		let body: unknown;
		server.use(
			http.patch(`${PRACTICE_PATH}/group`, async ({ request }) => {
				body = await request.json();
				await reply.promise;
				return HttpResponse.json({
					...catalog,
					practices: [{ ...savedPractice, groupSlug: "delivery" }],
				});
			}),
		);
		renderRouteAt("/admin/catalog/manage");

		const handleName = { name: `Reorder ${definition.name}` };
		const handle = await screen.findByRole("button", handleName, ROUTE_RENDER_WAIT);
		handle.focus();
		const user = userEvent.setup();
		await user.keyboard("[Space][ArrowRight][Space]");
		await waitFor(() => expect(body).toStrictEqual({ groupSlug: "delivery", position: 0 }));

		try {
			await waitFor(() =>
				expect(screen.getByRole("button", handleName).getAttribute("aria-disabled")).toBe("true"),
			);
			expect(document.activeElement).toBe(screen.getByRole("button", handleName));
		} finally {
			reply.resolve();
		}

		await waitFor(() =>
			expect(screen.getByRole("button", handleName).getAttribute("aria-disabled")).not.toBe("true"),
		);
		expect(document.activeElement).toBe(screen.getByRole("button", handleName));
	});

	it("moves a group down from its menu and returns focus to the group's actions", async () => {
		const catalog = mockCatalog({ groups: [packaging, delivery] });
		let body: unknown;
		server.use(
			http.patch("*/admin/practice-catalog/groups/reorder", async ({ request }) => {
				body = await request.json();
				catalog.groups = [
					{ ...delivery, position: 0 },
					{ ...packaging, position: 1 },
				];
				return HttpResponse.json(catalog);
			}),
		);
		renderRouteAt("/admin/catalog/manage");

		const actions = await screen.findByRole(
			"button",
			{ name: "More actions for Packaging work" },
			ROUTE_RENDER_WAIT,
		);
		const user = userEvent.setup();
		await user.click(actions);
		await user.click(await screen.findByRole("menuitem", { name: "Move down" }));

		await waitFor(() => expect(body).toStrictEqual({ slugs: ["delivery", "packaging"] }));
		await waitFor(() => {
			expect(precedes(screen.getByText("Delivery"), screen.getByText("Packaging work"))).toBe(true);
			expect(document.activeElement).toBe(actions);
		});
	});

	it("restores the Hephaestus order", async () => {
		const catalog = mockCatalog();
		let restored = false;
		server.use(
			http.delete("*/admin/practice-catalog/order", () => {
				restored = true;
				return HttpResponse.json(catalog);
			}),
		);
		renderRouteAt("/admin/catalog/manage");

		fireEvent.click(
			await screen.findByRole("button", { name: "Use Hephaestus order" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("alertdialog");
		fireEvent.click(within(dialog).getByRole("button", { name: "Use Hephaestus order" }));

		await waitFor(() => expect(restored).toBe(true));
	});

	it("restores the order and focus after a reorder conflict", async () => {
		mockCatalog({ groups: [packaging, delivery] });
		server.use(
			http.patch("*/admin/practice-catalog/groups/reorder", async () => {
				await delay(100);
				return HttpResponse.json({ status: 409, title: "Stale" }, { status: 409 });
			}),
		);
		renderRouteAt("/admin/catalog/manage");

		const packagingHeading = await screen.findByText(
			"Packaging work",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(precedes(packagingHeading, screen.getByText("Delivery"))).toBe(true);
		const actions = await screen.findByRole(
			"button",
			{ name: "More actions for Packaging work" },
			ROUTE_RENDER_WAIT,
		);
		fireEvent.click(actions);
		fireEvent.click(await screen.findByRole("menuitem", { name: "Move down" }));
		await waitFor(() =>
			expect(precedes(screen.getByText("Delivery"), screen.getByText("Packaging work"))).toBe(true),
		);

		await screen.findByText(
			"The catalog order changed before this move was saved. We reloaded the latest order.",
			undefined,
			ROUTE_RENDER_WAIT,
		);
		expect(precedes(screen.getByText("Packaging work"), screen.getByText("Delivery"))).toBe(true);
		await waitFor(() => expect(document.activeElement).toBe(actions));
	});

	it("moves a practice to another group", async () => {
		const catalog = mockCatalog({ groups: [packaging, delivery] });
		let body: unknown;
		server.use(
			http.patch(`${PRACTICE_PATH}/group`, async ({ request }) => {
				body = await request.json();
				return HttpResponse.json({
					...catalog,
					practices: catalog.practices.map((practice) => ({
						...practice,
						groupSlug: "delivery",
					})),
				});
			}),
		);
		renderRouteAt("/admin/catalog/manage");

		fireEvent.click(
			await screen.findByRole(
				"button",
				{ name: `More actions for ${definition.name}` },
				ROUTE_RENDER_WAIT,
			),
		);
		fireEvent.click(await screen.findByRole("menuitemradio", { name: "Delivery" }));

		await waitFor(() => expect(body).toStrictEqual({ groupSlug: "delivery", position: 0 }));
	});

	it("explains which practices group exclusion affects", async () => {
		const catalog = mockCatalog();
		let ifMatch: string | null = null;
		let body: unknown;
		server.use(
			http.patch("*/admin/practice-catalog/groups/:slug/status", async ({ request }) => {
				ifMatch = request.headers.get("if-match");
				body = await request.json();
				return HttpResponse.json({
					...catalog,
					groups: catalog.groups.map((group) => ({ ...group, excluded: true, offered: false })),
				});
			}),
		);
		renderRouteAt("/admin/catalog/manage");

		fireEvent.click(
			await screen.findByRole(
				"switch",
				{ name: "Include Packaging work for workspaces" },
				ROUTE_RENDER_WAIT,
			),
		);
		const confirmation = screen.getByRole("alertdialog");
		within(confirmation).getByText(/also excludes 1 included practice/u);
		within(confirmation).getByText(definition.name);
		fireEvent.click(within(confirmation).getByRole("button", { name: "Exclude group" }));

		await waitFor(() => expect(ifMatch).toBe('"group-tag-1"'));
		expect(body).toStrictEqual({ excluded: true });
	});

	it.each([
		{
			accepted: true,
			notice: "Group included for workspaces",
			reply: (catalog: { groups: CatalogGroup[]; practices: CatalogPractice[] }) =>
				HttpResponse.json({ ...catalog, groups: [packaging] }),
		},
		{
			accepted: false,
			notice: "We could not update the group",
			reply: () => HttpResponse.json({ status: 500 }, { status: 500 }),
		},
	])(
		"includes an excluded group only when the server accepts it ($accepted)",
		async ({ accepted, notice, reply }) => {
			const excluded = { ...packaging, excluded: true, offered: false };
			const catalog = mockCatalog({ groups: [excluded] });
			const response = deferred();
			let body: unknown;
			server.use(
				http.patch("*/admin/practice-catalog/groups/:slug/status", async ({ request }) => {
					body = await request.json();
					await response.promise;
					return reply(catalog);
				}),
			);
			renderRouteAt("/admin/catalog/manage");

			const toggle = await screen.findByRole(
				"switch",
				{ name: "Include Packaging work for workspaces" },
				ROUTE_RENDER_WAIT,
			);
			try {
				fireEvent.click(toggle);
				await waitFor(() => expect(body).toStrictEqual({ excluded: false }));
				expect(toggle.getAttribute("aria-checked")).toBe("false");
			} finally {
				response.resolve();
			}
			await screen.findByText(notice);
			await waitFor(() => expect(toggle.getAttribute("aria-checked")).toBe(String(accepted)));
		},
	);

	it("prevents a second catalog write while a group update is pending", async () => {
		const catalog = mockCatalog({ groups: [packaging, delivery] });
		server.use(
			http.patch("*/admin/practice-catalog/groups/:slug/status", async () => {
				await delay(500);
				return HttpResponse.json(catalog);
			}),
		);
		renderRouteAt("/admin/catalog/manage");

		fireEvent.click(
			await screen.findByRole(
				"switch",
				{ name: "Include Packaging work for workspaces" },
				ROUTE_RENDER_WAIT,
			),
		);
		fireEvent.click(screen.getByRole("button", { name: "Exclude group" }));

		await waitFor(() =>
			expect(
				screen
					.getByRole("switch", { name: "Include Delivery for workspaces" })
					.getAttribute("aria-disabled"),
			).toBe("true"),
		);
		expect(
			screen.getByRole("button", { name: "Use Hephaestus order" }).hasAttribute("disabled"),
		).toBe(true);
		expect(screen.getByRole("button", { name: "Create group" }).hasAttribute("disabled")).toBe(
			true,
		);
		expect(screen.getByRole("button", { name: "Create practice" }).hasAttribute("disabled")).toBe(
			true,
		);
	});

	it("sends the entry's tag when it excludes a practice", async () => {
		mockCatalog({ practices: [savedPractice] });
		let ifMatch: string | null = null;
		let body: unknown;
		server.use(
			http.patch(`${PRACTICE_PATH}/status`, async ({ request }) => {
				ifMatch = request.headers.get("if-match");
				body = await request.json();
				return HttpResponse.json({ ...savedPractice, excluded: true, offered: false });
			}),
		);
		renderRouteAt("/admin/catalog/manage");

		fireEvent.click(
			await screen.findByRole(
				"switch",
				{ name: `Include ${definition.name} for workspaces` },
				ROUTE_RENDER_WAIT,
			),
		);

		await waitFor(() => expect(ifMatch).toBe('"tag-1"'));
		expect(body).toStrictEqual({ excluded: true });
	});

	it.each([
		{ offered: true, blockedReason: null, notice: "Practice included for workspaces" },
		{
			offered: false,
			blockedReason: "Replace the script first.",
			notice: "Replace the script first.",
		},
	])(
		"excludes a practice and reports the saved availability on Undo ($offered)",
		async ({ offered, blockedReason, notice }) => {
			mockCatalog({ practices: [savedPractice] });
			const writes: { ifMatch: string | null; body: unknown }[] = [];
			const responses = [
				{ ...savedPractice, etag: "tag-2", excluded: true, offered: false },
				{ ...savedPractice, etag: "tag-3", offered, blockedReason },
			];
			server.use(
				http.patch(`${PRACTICE_PATH}/status`, async ({ request }) => {
					const body = await request.json();
					writes.push({ ifMatch: request.headers.get("if-match"), body });
					return HttpResponse.json(responses.shift());
				}),
			);
			const user = userEvent.setup();
			renderRouteAt("/admin/catalog/manage");

			await user.click(
				await screen.findByRole(
					"switch",
					{ name: `Include ${definition.name} for workspaces` },
					ROUTE_RENDER_WAIT,
				),
			);
			await screen.findByText("Practice excluded from workspaces");
			expect(screen.queryByRole("alertdialog")).toBeNull();
			await user.click(screen.getByRole("button", { name: "Undo" }));

			await screen.findByText(notice);
			expect(Boolean(screen.queryByText("Practice included for workspaces"))).toBe(offered);
			expect(writes).toStrictEqual([
				{ ifMatch: '"tag-1"', body: { excluded: true } },
				{ ifMatch: '"tag-2"', body: { excluded: false } },
			]);
		},
	);

	it("reports an Undo that fails after the admin left the catalog", async () => {
		mockCatalog({ practices: [savedPractice] });
		const responses = [
			HttpResponse.json({ ...savedPractice, etag: "tag-2", excluded: true, offered: false }),
			HttpResponse.json({ status: 412, detail: "The practice changed." }, { status: 412 }),
		];
		server.use(http.patch(`${PRACTICE_PATH}/status`, () => responses.shift()));
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter("/admin/catalog/manage");

		await user.click(
			await screen.findByRole(
				"switch",
				{ name: `Include ${definition.name} for workspaces` },
				ROUTE_RENDER_WAIT,
			),
		);
		await screen.findByText("Practice excluded from workspaces");
		await router.navigate({ to: "/admin/people" });
		await waitFor(() =>
			expect(
				screen.queryByRole("switch", { name: `Include ${definition.name} for workspaces` }),
			).toBeNull(),
		);
		await user.click(screen.getByRole("button", { name: "Undo" }));

		await screen.findByText(
			"The catalog changed before this action was saved. We reloaded the practice.",
		);
	});

	it("uses the status response tag when an inactive editor is reopened", async () => {
		mockCatalog({ practices: [savedPractice] });
		let latestTag = "tag-1";
		let updateIfMatch: string | null = null;
		server.use(
			http.get(PRACTICE_PATH, () => HttpResponse.json({ ...savedPractice, etag: latestTag })),
			http.patch(`${PRACTICE_PATH}/status`, () => {
				latestTag = "tag-2";
				return HttpResponse.json({
					...savedPractice,
					etag: latestTag,
					excluded: true,
					offered: false,
				});
			}),
			http.put(PRACTICE_PATH, ({ request }) => {
				updateIfMatch = request.headers.get("if-match");
				return HttpResponse.json({ ...savedPractice, etag: "tag-3" });
			}),
		);
		renderRouteAt("/admin/catalog?detail=practice-edit:describe-what-and-why");

		fireEvent.click(await screen.findByRole("button", { name: "Cancel" }, ROUTE_RENDER_WAIT));
		fireEvent.click(
			await screen.findByRole(
				"switch",
				{ name: `Include ${definition.name} for workspaces` },
				ROUTE_RENDER_WAIT,
			),
		);
		await waitFor(() => expect(latestTag).toBe("tag-2"));

		fireEvent.click(await screen.findByRole("link", { name: definition.name }));
		const name = await screen.findByRole("textbox", { name: /Name/u }, ROUTE_RENDER_WAIT);
		fireEvent.change(name, { target: { value: "Updated name" } });
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));

		await waitFor(() => expect(updateIfMatch).toBe('"tag-2"'));
	});

	it("restores the Hephaestus default with the entry's tag", async () => {
		const customized = {
			...savedPractice,
			state: "EDITED_HERE",
			workflowPackage: { ...handOffWorkflow, name: "Our workflow", steps: ["Check our template"] },
			shippedWorkflowPackage: handOffWorkflow,
			shipped: catalogPracticeDefinition({ criteria: "The Hephaestus criteria" }),
		} satisfies CatalogPractice;
		mockCatalog({ practices: [customized] });
		servePractice(customized);
		let ifMatch: string | null = null;
		server.use(
			http.delete(`${PRACTICE_PATH}/override`, ({ request }) => {
				ifMatch = request.headers.get("if-match");
				return HttpResponse.json({
					...customized,
					state: "FROM_HEPHAESTUS",
					definition: customized.shipped,
					workflowPackage: customized.shippedWorkflowPackage,
					etag: "tag-2",
				});
			}),
		);
		renderRouteAt("/admin/catalog?detail=practice-edit:describe-what-and-why");

		await screen.findByText("Our workflow · Check our template", {}, ROUTE_RENDER_WAIT);
		fireEvent.click(screen.getByRole("button", { name: "View Hephaestus default" }));
		await screen.findByText("Issue handoff · Read the description → Check the issue link");
		expect(screen.queryByText("Built-in")).toBeNull();
		fireEvent.click(
			await screen.findByRole("button", { name: "Restore Hephaestus default" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("alertdialog");
		fireEvent.click(within(dialog).getByRole("button", { name: "Restore Hephaestus default" }));

		await waitFor(() => expect(ifMatch).toBe('"tag-1"'));
		await screen.findByText("Uses Hephaestus default", undefined, ROUTE_RENDER_WAIT);
	});

	it("restores a group's Hephaestus default with the group's tag", async () => {
		const customized = {
			...packaging,
			state: "EDITED_HERE",
			name: "Our packaging",
		} satisfies CatalogGroup;
		mockCatalog({ groups: [customized] });
		server.use(
			http.get("*/admin/practice-catalog/groups/:slug", () => HttpResponse.json(customized)),
		);
		let ifMatch: string | null = null;
		server.use(
			http.delete("*/admin/practice-catalog/groups/:slug/override", ({ request }) => {
				ifMatch = request.headers.get("if-match");
				return HttpResponse.json({ ...packaging, etag: "group-tag-2" });
			}),
		);
		renderRouteAt("/admin/catalog?detail=group-edit:packaging");

		fireEvent.click(
			await screen.findByRole("button", { name: "Restore Hephaestus default" }, ROUTE_RENDER_WAIT),
		);
		const dialog = await screen.findByRole("alertdialog");
		fireEvent.click(within(dialog).getByRole("button", { name: "Restore Hephaestus default" }));

		await waitFor(() => expect(ifMatch).toBe('"group-tag-1"'));
	});

	it("shows the Hephaestus version before it is taken", async () => {
		const waiting = {
			...savedPractice,
			state: "UPDATE_WAITING",
			changeKind: "REVIEW",
			shipped: release.offered,
		} satisfies CatalogPractice;
		mockCatalog({ practices: [waiting] });
		servePractice(waiting);
		server.use(http.get(`${PRACTICE_PATH}/release`, () => HttpResponse.json(release)));
		renderRouteAt("/admin/catalog?detail=practice-edit:describe-what-and-why");

		await screen.findByText("The definition Hephaestus ships now", undefined, ROUTE_RENDER_WAIT);
		screen.getByText("Conflict");
	});

	const newPackage = {
		before: null,
		after: { key: "hand-off", practiceKey: "names-issue", version: null },
		added: ["workflow.ts"],
		changed: [],
		removed: [],
	};
	it.each([
		{
			packageChanges: null,
			offeredPackage: null,
			workflowChoice: "CURRENT",
			warnings: 0,
			choose: () => {
				expect(
					screen.queryByRole("radiogroup", { name: "Which workflow should check the practice?" }),
				).toBeNull();
			},
		},
		{
			packageChanges: newPackage,
			offeredPackage: handOffWorkflow,
			workflowChoice: "OFFERED",
			warnings: 1,
			choose: () => {
				screen.getByRole("radio", {
					name: /Proposed · Issue handoff · Read the description → Check the issue link/u,
					checked: true,
				});
			},
		},
		{
			packageChanges: newPackage,
			offeredPackage: handOffWorkflow,
			workflowChoice: "CURRENT",
			warnings: 0,
			choose: () => {
				fireEvent.click(screen.getByRole("radio", { name: "Current · Standard" }));
			},
		},
	])(
		"accepts the reviewed fields with $workflowChoice workflow and $warnings package warnings",
		async ({ packageChanges, offeredPackage, workflowChoice, warnings, choose }) => {
			const waiting = {
				...savedPractice,
				state: "UPDATE_WAITING",
				changeKind: "REVIEW",
			} satisfies CatalogPractice;
			mockCatalog({ practices: [waiting] });
			servePractice(waiting);
			let ifMatch: string | null = null;
			let body: unknown;
			server.use(
				http.get(`${PRACTICE_PATH}/release`, () =>
					HttpResponse.json({
						...release,
						offeredPackage,
						packageChanges,
					} satisfies CatalogPracticeRelease),
				),
				http.put(`${PRACTICE_PATH}/release`, async ({ request }) => {
					ifMatch = request.headers.get("if-match");
					body = await request.json();
					return HttpResponse.json({
						...savedPractice,
						definition: release.offered,
						state: "EDITED_HERE",
						etag: "tag-2",
					});
				}),
			);
			renderRouteAt("/admin/catalog?detail=practice-edit:describe-what-and-why");

			const radioGroup = await screen.findByRole(
				"radiogroup",
				{ name: "Use a version for Review criteria" },
				ROUTE_RENDER_WAIT,
			);
			choose();
			expect(screen.queryAllByText("Accepting changes the workflow package")).toHaveLength(
				warnings,
			);
			expect(screen.queryAllByText(/hand-off · names-issue/u)).toHaveLength(warnings);
			fireEvent.click(within(radioGroup).getByRole("radio", { name: "Proposed" }));
			fireEvent.click(screen.getByRole("button", { name: "Accept selected fields" }));

			await waitFor(() => expect(ifMatch).toBe('"release-tag"'));
			expect(body).toStrictEqual({
				choices: { CRITERIA: "OFFERED" },
				workflowChoice,
			});
		},
	);

	it("refreshes the practice when a release decision is stale", async () => {
		const waiting = { ...savedPractice, state: "UPDATE_WAITING" } satisfies CatalogPractice;
		mockCatalog({ practices: [waiting] });
		servePractice(waiting);
		server.use(
			http.get(`${PRACTICE_PATH}/release`, () => HttpResponse.json(release)),
			http.put(`${PRACTICE_PATH}/release`, () => {
				server.use(
					http.get(PRACTICE_PATH, () =>
						HttpResponse.json({
							...savedPractice,
							definition: { ...definition, name: "Latest catalog name" },
							etag: "tag-2",
							state: "EDITED_HERE",
						}),
					),
					http.get(`${PRACTICE_PATH}/release`, () => new HttpResponse(null, { status: 404 })),
				);
				return HttpResponse.json({ status: 412, title: "Stale" }, { status: 412 });
			}),
		);
		renderRouteAt("/admin/catalog?detail=practice-edit:describe-what-and-why");

		const radioGroup = await screen.findByRole(
			"radiogroup",
			{ name: "Use a version for Review criteria" },
			ROUTE_RENDER_WAIT,
		);
		fireEvent.click(within(radioGroup).getByRole("radio", { name: "Proposed" }));
		fireEvent.click(screen.getByRole("button", { name: "Accept selected fields" }));

		await screen.findByText("Customized on this instance", undefined, ROUTE_RENDER_WAIT);
		screen.getByDisplayValue("Latest catalog name");
		expect(
			screen.queryByRole("radiogroup", { name: "Use a version for Review criteria" }),
		).toBeNull();
	});

	it("lets a waiting update be declined, not only taken", async () => {
		const waiting = {
			...savedPractice,
			state: "UPDATE_WAITING",
			changeKind: "REVIEW",
		} satisfies CatalogPractice;
		mockCatalog({ practices: [waiting] });
		servePractice(waiting);
		let ifMatch: string | null = null;
		server.use(
			http.get(`${PRACTICE_PATH}/release`, () => HttpResponse.json(release)),
			http.put(`${PRACTICE_PATH}/override/acknowledgement`, ({ request }) => {
				ifMatch = request.headers.get("if-match");
				return HttpResponse.json({ ...savedPractice, state: "EDITED_HERE", etag: "tag-2" });
			}),
		);
		renderRouteAt("/admin/catalog?detail=practice-edit:describe-what-and-why");
		const name = await screen.findByRole("textbox", { name: /Name/u }, ROUTE_RENDER_WAIT);
		fireEvent.change(name, { target: { value: "Unsaved draft name" } });

		fireEvent.click(
			await screen.findByRole("button", { name: "Decline this update" }, ROUTE_RENDER_WAIT),
		);

		await waitFor(() => expect(ifMatch).toBe('"release-tag"'));
		await screen.findByText("Customized on this instance", undefined, ROUTE_RENDER_WAIT);
		expect(name).toHaveProperty("value", "Unsaved draft name");
	});

	it("keeps a removed default as a custom practice", async () => {
		const removed = { ...savedPractice, state: "NO_LONGER_SHIPPED" } satisfies CatalogPractice;
		mockCatalog({ practices: [removed] });
		servePractice(removed);
		let ifMatch: string | null = null;
		server.use(
			http.put(`${PRACTICE_PATH}/override/acknowledgement`, ({ request }) => {
				ifMatch = request.headers.get("if-match");
				return HttpResponse.json({ ...savedPractice, state: "YOURS", etag: "tag-2" });
			}),
		);
		renderRouteAt("/admin/catalog?detail=practice-edit:describe-what-and-why");

		fireEvent.click(
			await screen.findByRole(
				"button",
				{ name: "Keep saved version as custom" },
				ROUTE_RENDER_WAIT,
			),
		);

		await waitFor(() => expect(ifMatch).toBe('"tag-1"'));
		await screen.findByText("No Hephaestus default", undefined, ROUTE_RENDER_WAIT);
	});

	it("preserves the draft and refreshes the tag after an edit conflict", async () => {
		mockCatalog({ practices: [savedPractice] });
		let currentEtag = "tag-1";
		let lastIfMatch: string | null = null;
		server.use(
			http.get(PRACTICE_PATH, () => HttpResponse.json({ ...savedPractice, etag: currentEtag })),
			http.put(
				PRACTICE_PATH,
				({ request }) => {
					lastIfMatch = request.headers.get("if-match");
					currentEtag = "tag-2";
					return HttpResponse.json({ status: 412, title: "Stale" }, { status: 412 });
				},
				{ once: true },
			),
			http.put(PRACTICE_PATH, ({ request }) => {
				lastIfMatch = request.headers.get("if-match");
				return HttpResponse.json({ ...savedPractice, etag: "tag-3" });
			}),
		);
		renderRouteAt("/admin/catalog?detail=practice-edit:describe-what-and-why");

		const name = await screen.findByRole("textbox", { name: /Name/u }, ROUTE_RENDER_WAIT);
		fireEvent.change(name, { target: { value: "My unsaved draft" } });
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
		await screen.findByText("This practice changed while you were editing");

		fireEvent.click(screen.getByRole("button", { name: "Continue with your draft" }));
		await waitFor(() =>
			expect(screen.getByRole<HTMLInputElement>("textbox", { name: /Name/u }).value).toBe(
				"My unsaved draft",
			),
		);
		fireEvent.click(screen.getByRole("button", { name: "Save changes" }));

		await waitFor(() => expect(lastIfMatch).toBe('"tag-2"'));
	});
});

it("clears every catalog filter and restores the practice", async () => {
	mockCatalog();
	const { router } = renderRouteAtWithRouter(
		"/admin/catalog?q=absent&status=NOT_OFFERED&kind=scm.issue&review=true",
	);
	fireEvent.click(
		await screen.findByRole("button", { name: "Clear search and filters" }, ROUTE_RENDER_WAIT),
	);
	await within(screen.getByRole("region", { name: "Practices by group" })).findByRole(
		"button",
		{ name: definition.name },
		ROUTE_RENDER_WAIT,
	);
	expect(router.state.location.searchStr).toBe("");
});

async function decideUpdate(action: string) {
	if (action === "release") {
		const group = await screen.findByRole("radiogroup", {
			name: "Use a version for Review criteria",
		});
		fireEvent.click(within(group).getByRole("radio", { name: "Proposed" }));
		fireEvent.click(screen.getByRole("button", { name: "Accept selected fields" }));
		fireEvent.click(
			within(await screen.findByRole("alertdialog")).getByRole("button", {
				name: "Accept selected fields",
			}),
		);
	} else {
		fireEvent.click(await screen.findByRole("button", { name: "Decline this update" }));
	}
}
it.each(["release", "override/acknowledgement"])(
	"keeps the draft until the author continues after a stale %s",
	async (action) => {
		const waiting = { ...savedPractice, state: "UPDATE_WAITING" } satisfies CatalogPractice;
		mockCatalog({ practices: [waiting] });
		servePractice(waiting);
		let saved: unknown;
		server.use(
			http.get(`${PRACTICE_PATH}/release`, () => HttpResponse.json(release)),
			http.put(`${PRACTICE_PATH}/${action}`, () => {
				servePractice({
					...savedPractice,
					etag: "tag-2",
					definition: { ...definition, name: "Other edit" },
				});
				return HttpResponse.json({ status: 412 }, { status: 412 });
			}),
			http.put(PRACTICE_PATH, async ({ request }) => {
				saved = { tag: request.headers.get("If-Match"), body: await request.json() };
				return HttpResponse.json(savedPractice);
			}),
		);
		renderRouteAt("/admin/catalog?detail=practice-edit:describe-what-and-why");
		fireEvent.change(await screen.findByRole("textbox", { name: /Name/u }, ROUTE_RENDER_WAIT), {
			target: { value: "Local edit" },
		});
		await decideUpdate(action);
		const proceed = await screen.findByRole("button", { name: "Continue with your draft" });
		const save = screen.getByRole("button", { name: "Save changes" });
		expect(save).toHaveProperty("disabled", true);
		fireEvent.click(proceed);
		await waitFor(() => expect(save).toHaveProperty("disabled", false));
		fireEvent.click(save);
		await waitFor(() =>
			expect(saved).toMatchObject({ tag: '"tag-2"', body: { definition: { name: "Local edit" } } }),
		);
	},
);

function openWaitingPractice() {
	const waiting = { ...savedPractice, state: "UPDATE_WAITING" } satisfies CatalogPractice;
	mockCatalog({ practices: [waiting] });
	servePractice(waiting);
	server.use(http.get(`${PRACTICE_PATH}/release`, () => HttpResponse.json(release)));
	renderRouteAt("/admin/catalog?detail=practice-edit:describe-what-and-why");
}

it("blocks both release decisions during a definition save", async () => {
	const response = deferred<Response>();
	openWaitingPractice();
	server.use(http.put(PRACTICE_PATH, async () => response.promise));
	const group = await screen.findByRole(
		"radiogroup",
		{ name: "Use a version for Review criteria" },
		ROUTE_RENDER_WAIT,
	);
	fireEvent.click(within(group).getByRole("radio", { name: "Proposed" }));
	fireEvent.change(screen.getByRole("textbox", { name: /Name/u }), {
		target: { value: "Edited here" },
	});
	fireEvent.click(screen.getByRole("button", { name: "Save changes" }));
	try {
		await screen.findByRole("button", { name: "Saving…" });
		for (const name of ["Accept selected fields", "Decline this update"]) {
			expect(screen.getByRole("button", { name })).toHaveProperty("disabled", true);
		}
	} finally {
		response.resolve(HttpResponse.json(savedPractice));
	}
});

it("blocks saving while declining a release", async () => {
	const response = deferred<Response>();
	openWaitingPractice();
	server.use(http.put(`${PRACTICE_PATH}/override/acknowledgement`, async () => response.promise));
	fireEvent.click(
		await screen.findByRole("button", { name: "Decline this update" }, ROUTE_RENDER_WAIT),
	);
	try {
		await screen.findByRole("button", { name: "Declining update…" });
		expect(screen.getByRole("button", { name: "Save changes" })).toHaveProperty("disabled", true);
	} finally {
		response.resolve(HttpResponse.json(savedPractice));
	}
});

it("reloads the fields when retrying a failed clean refresh", async () => {
	openWaitingPractice();
	server.use(
		http.put(`${PRACTICE_PATH}/override/acknowledgement`, () => {
			servePractice({
				...savedPractice,
				etag: "tag-2",
				definition: { ...definition, name: "Latest catalog name" },
			});
			server.use(http.get(PRACTICE_PATH, outage, { once: true }));
			return HttpResponse.json({ status: 412 }, { status: 412 });
		}),
	);
	fireEvent.click(
		await screen.findByRole("button", { name: "Decline this update" }, ROUTE_RENDER_WAIT),
	);
	fireEvent.click(await screen.findByRole("button", { name: "Continue with your draft" }));
	await screen.findByDisplayValue("Latest catalog name");
});

it("opens the catalog for reading and keeps the filters through Manage", async () => {
	mockCatalog({ practices: [savedPractice] });
	const { router } = renderRouteAtWithRouter(
		"/admin/catalog?q=Packaging&status=OFFERED&kind=scm.pull_request",
	);
	const manage = await screen.findByRole("link", { name: "Manage" }, ROUTE_RENDER_WAIT);
	await screen.findByRole("button", { name: definition.name });
	expect(screen.queryByRole("switch")).toBeNull();
	const filters = router.state.location.search;
	fireEvent.click(manage);
	const back = await screen.findByRole(
		"link",
		{ name: "Back to Practice catalog" },
		ROUTE_RENDER_WAIT,
	);
	expect(router.state.location.pathname).toBe("/admin/catalog/manage");
	expect(router.state.location.search).toStrictEqual(filters);
	fireEvent.click(back);
	await screen.findByRole("button", { name: definition.name }, ROUTE_RENDER_WAIT);
	expect(router.state.location.pathname).toBe("/admin/catalog");
	expect(router.state.location.search).toStrictEqual(filters);
});

it("keeps the compared version with the catalog entry tag", async () => {
	const catalog = mockCatalog({
		practices: [
			{ ...savedPractice, shipped: release.offered, state: "UPDATE_WAITING", changeKind: "REVIEW" },
		],
	});
	let ifMatch: string | null = null;
	server.use(
		http.put(`${PRACTICE_PATH}/override/acknowledgement`, ({ request }) => {
			ifMatch = request.headers.get("if-match");
			catalog.practices = [{ ...savedPractice, state: "EDITED_HERE", etag: "tag-2" }];
			return HttpResponse.json(catalog.practices[0]);
		}),
	);
	renderRouteAt("/admin/catalog");
	fireEvent.click(
		await screen.findByRole("button", { name: "1 update from Hephaestus" }, ROUTE_RENDER_WAIT),
	);
	await screen.findByText(release.offered.criteria, {}, ROUTE_RENDER_WAIT);
	screen.getByText(savedPractice.definition.criteria);
	fireEvent.click(screen.getByRole("button", { name: "Keep saved version" }));
	await screen.findByText("Saved version kept");
	expect(ifMatch).toBe('"tag-1"');
	await waitFor(() =>
		expect(screen.queryByRole("button", { name: "1 update from Hephaestus" })).toBeNull(),
	);
});
