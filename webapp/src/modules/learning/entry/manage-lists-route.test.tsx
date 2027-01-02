import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it, vi } from "vitest";

import { server } from "@/mocks/server";
import { deferred, nextFrame } from "@/test/async";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

import {
	API,
	byRole,
	comeBack,
	MANAGE,
	refused,
	serveManage,
	serveWorkspace,
} from "./learning-server-fixture";
import { catalogItems, offeredPractice } from "./manage-examples";

const LISTS = [
	["outcomes", "Split a large change into parts"],
	["activities", "Split your next change"],
	["resources", "How to stack changes"],
] as const;

beforeAll(
	async () =>
		loadRouteCode(
			...LISTS.map(([kind]) => `${MANAGE}/${kind}`),
			`${MANAGE}/resources/ask-early`,
			`${MANAGE}/catalog`,
			`${MANAGE}/releases`,
			"/w/acme/learning/resources",
		),
	ROUTE_RENDER_WAIT.timeout,
);

describe("the pages of Learning > Manage", () => {
	it.each(LISTS)("lists the %s with a link to each page", async (kind, name) => {
		serveManage();
		renderRouteAtWithRouter(`${MANAGE}/${kind}`);
		const [link] = await screen.findAllByRole(
			"link",
			{ name: new RegExp(name, "u") },
			ROUTE_RENDER_WAIT,
		);
		expect(link?.getAttribute("href")).toMatch(new RegExp(`^${MANAGE}/${kind}/`, "u"));
	});

	it.each(["/outcomes", "/resources/ask-early", "/catalog", "/releases"])(
		"does not open %s for a member, and asks Learning for nothing",
		async (page) => {
			serveWorkspace("MEMBER");
			const asked = vi.fn(() => new HttpResponse(null, { status: 403 }));
			server.use(http.get(`${API}/*`, asked));
			const { router } = renderRouteAtWithRouter(`${MANAGE}${page}`);
			await waitFor(
				() => expect(router.state.location.pathname).not.toContain("/admin"),
				ROUTE_RENDER_WAIT,
			);
			expect(asked).not.toHaveBeenCalled();
		},
	);

	it("keeps the search in the address", async () => {
		serveManage();
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(`${MANAGE}/resources`);
		await user.type(await byRole("searchbox", { name: /Search/u }), "stack");
		await waitFor(() => expect(router.state.location.search).toStrictEqual({ search: "stack" }));
		expect(screen.queryByRole("link", { name: /Ask early/u })).toBeNull();
	});
});

const partsOf = async (name: string) =>
	within(await byRole("navigation", { name })).getAllByRole("link");
const current = (links: HTMLElement[]) =>
	links.filter((link) => link.hasAttribute("aria-current")).map((link) => link.textContent);

describe("the way between the lists", () => {
	it("keeps an admin under Manage from list to list, and keeps the search and the type", async () => {
		serveManage();
		const user = userEvent.setup();
		const narrowed = "resources?search=stack&type=GUIDE";
		const { router } = renderRouteAtWithRouter(`/w/acme/learning/${narrowed}`);
		await partsOf("View or manage");
		await user.click(screen.getByRole("link", { name: "Manage" }));
		await waitFor(
			() => expect(router.state.resolvedLocation?.href).toBe(`${MANAGE}/${narrowed}`),
			ROUTE_RENDER_WAIT,
		);
		const tabs = await partsOf("Learning");
		expect(tabs.map((tab) => tab.textContent)).toStrictEqual([
			"Outcomes",
			"Activities",
			"Resources",
		]);
		expect(current(tabs)).toStrictEqual(["Resources"]);

		await user.click(screen.getByRole("link", { name: "Activities" }));
		await waitFor(
			() => expect(router.state.resolvedLocation?.pathname).toBe(`${MANAGE}/activities`),
			ROUTE_RENDER_WAIT,
		);
		expect(current(await partsOf("View or manage"))).toStrictEqual(["Manage"]);
		expect(screen.getByRole("link", { name: "View" }).getAttribute("href")).toBe(
			"/w/acme/learning/activities",
		);
	});

	it("gives an instance admin who is not a member the Manage lists as tabs, without a switch", async () => {
		serveManage();
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([])),
			// The server answers a non-member with 400, not 403.
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json({ status: 400, title: "Bad Request" }, { status: 400 }),
			),
		);
		renderRouteAtWithRouter(`${MANAGE}/outcomes`);
		const tabs = await partsOf("Learning");
		expect(tabs.map((tab) => tab.getAttribute("href"))).toStrictEqual([
			`${MANAGE}/outcomes`,
			`${MANAGE}/activities`,
			`${MANAGE}/resources`,
		]);
		expect(screen.queryByRole("navigation", { name: "View or manage" })).toBeNull();
	});
});

describe("an admin keeps the list", () => {
	it("archives a practice, and Undo brings it back", async () => {
		const { held } = serveManage();
		const user = userEvent.setup();
		renderRouteAtWithRouter(`${MANAGE}/resources`);
		await user.click(
			await byRole("button", { name: "More actions for Ask early when you are stuck" }),
		);
		await user.click(await byRole("menuitem", { name: "Archive" }));
		await user.click(await byRole("button", { name: "Undo" }));
		await waitFor(() =>
			expect(held.writes).toStrictEqual([
				["state of ask-early", "ARCHIVED"],
				["state of ask-early", "ACTIVE"],
			]),
		);
	});

	it("moves a competency from the order that the admin saw", async () => {
		const { held } = serveManage();
		const answer = deferred();
		server.use(
			http.put<never, { from: string[]; to: string[] }>(
				`${API}/outcomes/order`,
				async ({ request }) => {
					held.writes.push(["order", await request.json()]);
					await answer.promise;
					return new HttpResponse(null, { status: 204 });
				},
			),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter(`${MANAGE}/outcomes`);
		await user.click(
			await byRole("button", { name: "More actions for Limiting work to one thing" }),
		);
		await user.click(await byRole("menuitem", { name: "Move down" }));
		await waitFor(() => expect(held.writes).toHaveLength(1));
		const [first, second, ...rest] = [
			"limiting-work-to-one-thing",
			"writing-maintainable-code",
			"testing-your-changes",
			"working-together",
		];
		expect(held.writes).toStrictEqual([
			["order", { from: [first, second, ...rest], to: [second, first, ...rest] }],
		]);

		// Another read brings the order of the server while the new one is still on its way.
		comeBack();
		await waitFor(() => expect(held.listReads).toBe(2));
		await nextFrame();
		const menus = screen.getAllByRole("button", {
			name: /^More actions for (?:Limiting work to one thing|Writing maintainable code)$/u,
		});
		expect(menus.map((menu) => menu.getAttribute("aria-label"))).toStrictEqual([
			"More actions for Writing maintainable code",
			"More actions for Limiting work to one thing",
		]);
		answer.resolve();
	});

	it("creates a practice and opens its page", async () => {
		const { held } = serveManage();
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(`${MANAGE}/resources`);
		await user.click(await byRole("button", { name: "New resource" }));
		await user.type(await byRole("textbox", { name: "Name" }), "Review in pairs");
		await user.click(screen.getByRole("button", { name: "Create practice" }));

		await waitFor(() =>
			expect(router.state.location.pathname).toBe(`${MANAGE}/resources/review-in-pairs`),
		);
		await byRole("heading", { name: "Review in pairs" });
		expect(document.activeElement).toBe(screen.getByRole("main"));
		expect(held.writes).toMatchObject([
			[
				"create",
				{
					type: "PRACTICE",
					key: "review-in-pairs",
					helpsWith: [],
					content: { name: "Review in pairs" },
				},
			],
		]);
	});
});

const OTHER = "Write the decision down";
const nameOf = (wanted: string) => catalogItems.find(({ key }) => key === wanted)?.name ?? wanted;

const openText = async () => {
	const user = userEvent.setup();
	renderRouteAtWithRouter(`${MANAGE}/catalog`);
	const [open] = await screen.findAllByRole(
		"button",
		{ name: /^Read and take ?Split a large change before review$/u },
		ROUTE_RENDER_WAIT,
	);
	if (open === undefined) {
		throw new Error("The catalog does not offer the practice");
	}
	await user.click(open);
	return { user, sheet: await byRole("dialog", { name: offeredPractice.text.name }) };
};

describe("an admin takes from the catalog", () => {
	it("takes the text that the admin read, and asks again when the catalog changed it", async () => {
		serveManage();
		const tags: unknown[] = [];
		const tagNow = vi.fn(() => "first");
		const textNow = vi.fn(() => HttpResponse.json({ ...offeredPractice, offeredTag: tagNow() }));
		server.use(
			http.get(`${API}/catalog/:key`, textNow),
			http.post<never, { offeredTag: string }>(`${API}/catalog/:key`, async ({ request }) => {
				const sent = await request.json();
				tags.push(sent.offeredTag);
				return refused("changed-since-shown");
			}),
		);
		const { user, sheet } = await openText();
		const take = await within(sheet).findByRole("button", { name: "Take" });
		tagNow.mockReturnValue("second");
		// The read after the refusal fails first. The text stays, and the next answer still says what changed.
		textNow.mockReturnValueOnce(HttpResponse.json({ status: 500, title: "" }, { status: 500 }));
		await user.click(take);
		await within(sheet).findByText("We could not refresh this text");
		await user.click(within(sheet).getByRole("button", { name: /again|retry/iu }));
		await within(sheet).findByText("The catalog changed this while you read it");
		expect(tags).toStrictEqual(["first"]);
	});

	it("leaves the sheet that the admin opened after the take, and says when that take was refused", async () => {
		const { held } = serveManage();
		const taken = deferred();
		const refusedLater = deferred();
		const take = vi
			.fn<() => Promise<Response>>()
			.mockImplementationOnce(async () => {
				await taken.promise;
				return new HttpResponse(null, { status: 201 });
			})
			.mockImplementationOnce(async () => {
				await refusedLater.promise;
				return refused("changed-since-shown");
			});
		server.use(
			http.get<{ key: string }>(`${API}/catalog/:key`, ({ params: { key } }) =>
				HttpResponse.json({
					...offeredPractice,
					key,
					text: { ...offeredPractice.text, name: nameOf(key) },
				}),
			),
			http.post(`${API}/catalog/:key`, take),
		);
		const { user, sheet } = await openText();
		await user.click(await within(sheet).findByRole("button", { name: "Take" }));
		await user.keyboard("{Escape}");
		await user.click(
			await byRole("button", { name: new RegExp(`^Read and take ?${OTHER}$`, "u") }),
		);
		const other = await byRole("dialog", { name: OTHER });
		taken.resolve();
		await screen.findByText("Members see it now.");
		expect(other.isConnected).toBe(true);
		expect(held.listReads).toBeGreaterThan(1);

		await user.click(await within(other).findByRole("button", { name: /^Take/u }));
		await waitFor(() => expect(take).toHaveBeenCalledTimes(2));
		await user.keyboard("{Escape}");
		refusedLater.resolve();
		await screen.findByText(`We did not take “${OTHER}”`);
	});
});

describe("an admin decides about a new text of the catalog", () => {
	it("opens the entry that the address names and sends what the admin compared", async () => {
		serveManage();
		const bodies: unknown[] = [];
		server.use(
			http.post(`${API}/releases/:key/take`, async ({ params, request }) => {
				bodies.push([params.key, await request.json()]);
				return refused("changed-since-shown");
			}),
		);
		const user = userEvent.setup();
		renderRouteAtWithRouter(`${MANAGE}/releases?entry=keep-the-change-reviewable`);
		const open = await byRole("button", { name: /^Keep the change reviewable/u, expanded: true });
		const take = await byRole("button", { name: /^Take the new text/u });
		await user.click(take);
		await waitFor(() =>
			expect(bodies).toStrictEqual([
				["keep-the-change-reviewable", { currentVersion: 1, offeredTag: "v2.4.0" }],
			]),
		);
		// The server refused, so the release waits for a second look.
		await screen.findByText("This text changed after you opened the page");
		expect(open.isConnected).toBe(true);
	});
});
