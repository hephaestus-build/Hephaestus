import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it, vi } from "vitest";
import type {
	ChangeKeysRequest,
	LearningCatalogEntry,
	SaveLearningCatalogEntryRequest,
	WorkspaceMembership,
} from "@/api/types.gen";

import { currentUser } from "@/mocks/fixtures/auth";
import { server } from "@/mocks/server";
import { byRole, refused, serveWorkspace } from "@/modules/learning/entry/learning-server-fixture";
import { deferred } from "@/test/async";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

import { catalogEntries, catalogEntryByKey, itemOf } from "./catalog-examples";

const CATALOG = "/admin/learning-catalog";
const API = "*/admin/learning-catalog";
/** As Hephaestus brings it. */
const RELEASED = "limiting-work";
/** Changed here, and Hephaestus has a newer text. */
const WAITING = "one-logical-change";
/** Written here, so to end its text takes it out of the catalog. */
const OWN = "explaining-decisions";

beforeAll(async () => loadRouteCode(CATALOG, `${CATALOG}/${RELEASED}`), ROUTE_RENDER_WAIT.timeout);

function signIn(user: { appRole: string; roles?: string[] }, role: WorkspaceMembership["role"]) {
	serveWorkspace(role);
	server.use(http.get("*/user", () => HttpResponse.json({ ...currentUser, roles: [], ...user })));
}

/** What every write answers first: the entry is gone, or the admin saw an older one. */
const check = (entry: LearningCatalogEntry | undefined, tag: string | null) => {
	if (entry === undefined) {
		return HttpResponse.json({ title: "Not Found", status: 404 }, { status: 404 });
	}
	return entry.tag === tag ? undefined : refused("changed-since-shown");
};

/** The catalog as the server holds it. A test changes it to play another admin. */
function serveCatalog() {
	const held = {
		entries: catalogEntries,
		/** Every write, with its body or its query. */
		writes: [] as [string, unknown][],
		/** A read of one entry waits for this. */
		read: Promise.resolve(),
	};
	const find = (key: string) => held.entries.find((entry) => entry.key === key);
	let writes = 0;
	const change = (entry: LearningCatalogEntry, rest: Partial<LearningCatalogEntry>) => {
		writes += 1;
		const next = { ...entry, ...rest, tag: `written-${writes}` };
		held.entries = held.entries.some(({ key }) => key === next.key)
			? held.entries.map((other) => (other.key === next.key ? next : other))
			: [...held.entries, next];
		return next;
	};
	signIn({ appRole: "APP_ADMIN" }, "MEMBER");
	server.use(
		http.get("*/admin/settings/silent-mode", () =>
			HttpResponse.json({ engaged: false, etag: '"1"' }),
		),
		http.get("*/admin/settings/emergency-stop", () =>
			HttpResponse.json({ engaged: false, etag: '"1"' }),
		),
		http.get(`${API}/entries`, () => HttpResponse.json(held.entries.map(itemOf))),
		http.get<{ key: string }>(`${API}/entries/:key`, async ({ params: { key } }) => {
			await held.read;
			const entry = find(key);
			return entry === undefined
				? HttpResponse.json({ title: "Not Found", status: 404 }, { status: 404 })
				: HttpResponse.json(entry);
		}),
		http.put<{ key: string }, SaveLearningCatalogEntryRequest>(
			`${API}/entries/:key`,
			async ({ params: { key }, request }) => {
				const body = await request.json();
				held.writes.push([`save ${key}`, body]);
				const entry = find(key);
				if (body.tag === null) {
					return entry === undefined
						? HttpResponse.json(
								change(catalogEntryByKey(RELEASED), {
									key,
									type: body.type,
									content: body.content,
									released: null,
									state: "OWN",
								}),
							)
						: refused("learning-key-in-use", { detail: "The catalog already has this key." });
				}
				const problem = check(entry, body.tag);
				return entry === undefined || problem
					? problem
					: HttpResponse.json(change(entry, { content: body.content, state: "CHANGED_HERE" }));
			},
		),
		http.put<{ key: string }, { tag: string }>(
			`${API}/entries/:key/own-text`,
			async ({ params: { key }, request }) => {
				const { tag } = await request.json();
				held.writes.push([`keep ${key}`, tag]);
				const entry = find(key);
				const problem = check(entry, tag);
				return entry === undefined || problem
					? problem
					: HttpResponse.json(change(entry, { state: "CHANGED_HERE" }));
			},
		),
		http.patch<{ key: string }, { tag: string; offered: boolean }>(
			`${API}/entries/:key/offered`,
			async ({ params: { key }, request }) => {
				const { tag, offered } = await request.json();
				held.writes.push([`offer ${key}`, offered]);
				const entry = find(key);
				const problem = check(entry, tag);
				return entry === undefined || problem
					? problem
					: HttpResponse.json(change(entry, { offered }));
			},
		),
		http.delete<{ key: string }>(`${API}/entries/:key`, ({ params: { key }, request }) => {
			const tag = new URL(request.url).searchParams.get("tag");
			held.writes.push([`reset ${key}`, tag]);
			const entry = find(key);
			const problem = check(entry, tag);
			if (entry === undefined || problem) {
				return problem;
			}
			if (entry.released === null) {
				held.entries = held.entries.filter((other) => other !== entry);
			} else {
				change(entry, { content: entry.released, state: "RELEASED" });
			}
			return new HttpResponse(null, { status: 204 });
		}),
		http.put<never, ChangeKeysRequest>(`${API}/order`, async ({ request }) => {
			held.writes.push(["order", await request.json()]);
			return new HttpResponse(null, { status: 204 });
		}),
	);
	/** Another admin writes the entry first. */
	const writeElsewhere = (key: string, rest: Partial<LearningCatalogEntry>) =>
		change(catalogEntryByKey(key), rest);
	return { held, find, writeElsewhere };
}

const valueOf = (control: HTMLElement) => {
	if (!(control instanceof HTMLTextAreaElement || control instanceof HTMLInputElement)) {
		throw new TypeError("Not a text field");
	}
	return control.value;
};

const summaryOf = () => valueOf(screen.getByRole("textbox", { name: "Summary" }));

async function openEntry(key: string) {
	const user = userEvent.setup();
	const { router } = renderRouteAtWithRouter(`${CATALOG}/${key}`);
	return { user, router, summary: await byRole("textbox", { name: "Summary" }) };
}

const WITHOUT_ACCESS = [
	{ who: "a member", role: "MEMBER", roles: [] },
	{ who: "a workspace admin", role: "ADMIN", roles: [] },
	{ who: "a workspace owner", role: "OWNER", roles: [] },
	{ who: "an organization admin", role: "MEMBER", roles: ["organization_admin"] },
] as const;

describe("who opens the Learning catalog", () => {
	it.each(
		WITHOUT_ACCESS.flatMap((person) =>
			[CATALOG, `${CATALOG}/${RELEASED}`].map((address) => ({ ...person, address })),
		),
	)("does not open $address for $who, and asks for nothing", async ({ role, roles, address }) => {
		signIn({ appRole: "APP_USER", roles: [...roles] }, role);
		const asked = vi.fn(() => new HttpResponse(null, { status: 403 }));
		server.use(http.all(`${API}/*`, asked));
		const { router } = renderRouteAtWithRouter(address);
		await waitFor(
			() => expect(router.state.location.pathname).not.toContain("/admin"),
			ROUTE_RENDER_WAIT,
		);
		expect(asked).not.toHaveBeenCalled();
	});
});

describe("an instance admin keeps the catalog", () => {
	it("keeps the search in the address, and opens an entry", async () => {
		serveCatalog();
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(CATALOG);
		await user.type(await byRole("searchbox", { name: "Search the catalog" }), "stack");
		await waitFor(() => expect(router.state.location.search).toMatchObject({ search: "stack" }));
		await user.click(screen.getByRole("link", { name: "How to stack changes" }));
		await byRole("heading", { level: 1, name: "How to stack changes" });
		expect(router.state.location.pathname).toBe(`${CATALOG}/stacked-changes`);
		expect(screen.queryByRole("radio", { name: "In our work" })).toBeNull();
	});

	it("excludes an entry, and Undo includes it again", async () => {
		const { held, find } = serveCatalog();
		const user = userEvent.setup();
		renderRouteAtWithRouter(CATALOG);
		await user.click(
			await byRole("button", { name: "More actions for Limiting work to one thing" }),
		);
		await user.click(await byRole("menuitem", { name: "Exclude from workspaces" }));
		await user.click(await byRole("button", { name: "Undo" }));
		await waitFor(() =>
			expect(held.writes).toStrictEqual([
				[`offer ${RELEASED}`, false],
				[`offer ${RELEASED}`, true],
			]),
		);
		await waitFor(() => expect(find(RELEASED)?.offered).toBe(true));
	});

	it("moves a competency from the order that the admin saw", async () => {
		const { held } = serveCatalog();
		const user = userEvent.setup();
		renderRouteAtWithRouter(CATALOG);
		await user.click(
			await byRole("button", { name: "More actions for Limiting work to one thing" }),
		);
		await user.click(await byRole("menuitem", { name: "Move down" }));
		await waitFor(() =>
			expect(held.writes).toStrictEqual([
				[
					"order",
					{
						from: [RELEASED, "working-together", OWN],
						to: ["working-together", RELEASED, OWN],
					},
				],
			]),
		);
	});

	it("adds an entry with the first save, and then saves it with its tag", async () => {
		const { held } = serveCatalog();
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(CATALOG);
		await waitFor(
			() =>
				expect(screen.getByRole("button", { name: "New entry" }).hasAttribute("disabled")).toBe(
					false,
				),
			ROUTE_RENDER_WAIT,
		);
		await user.click(screen.getByRole("button", { name: "New entry" }));
		await user.type(await byRole("textbox", { name: "Name" }), "Asking for help");
		await user.click(screen.getByRole("button", { name: "Create competency" }));

		await user.type(await byRole("textbox", { name: "Summary" }), "You ask early.");
		expect(held.writes).toStrictEqual([]);
		await user.click(screen.getByRole("button", { name: "Add to the catalog" }));
		await waitFor(() => expect(router.state.location.search).not.toHaveProperty("add"));
		expect(router.state.location.pathname).toBe(`${CATALOG}/asking-for-help`);
		await waitFor(() => expect(summaryOf()).toBe("You ask early."));

		await user.type(screen.getByRole("textbox", { name: "Summary" }), " And often.");
		await user.click(screen.getByRole("button", { name: "Save" }));
		await waitFor(() => expect(held.writes).toHaveLength(2));
		expect(held.writes).toMatchObject([
			[
				"save asking-for-help",
				{ type: "COMPETENCY", tag: null, content: { text: { summary: "You ask early." } } },
			],
			[
				"save asking-for-help",
				{ tag: "written-1", content: { text: { summary: "You ask early. And often." } } },
			],
		]);
	});

	it("says that another admin took the key first, and keeps the text", async () => {
		const { writeElsewhere } = serveCatalog();
		const user = userEvent.setup();
		renderRouteAtWithRouter(`${CATALOG}/asking-for-help?add=COMPETENCY&name=Asking%20for%20help`);
		await user.type(await byRole("textbox", { name: "Summary" }), "Mine.");
		writeElsewhere(RELEASED, { key: "asking-for-help" });
		await user.click(screen.getByRole("button", { name: "Add to the catalog" }));
		await screen.findByText("The catalog already has this key.");
		expect(summaryOf()).toBe("Mine.");
	});

	it("keeps the text when another admin saved first, and saves it over theirs on request", async () => {
		const { held, find, writeElsewhere } = serveCatalog();
		const { user, summary } = await openEntry(RELEASED);
		await user.clear(summary);
		await user.type(summary, "Mine.");
		writeElsewhere(RELEASED, { state: "CHANGED_HERE" });
		await user.click(screen.getByRole("button", { name: "Save" }));
		const answer = deferred();
		held.read = answer.promise;
		await user.click(await byRole("button", { name: "Save mine" }));
		// What the admin writes while the page reads would be in no save.
		expect(summary.matches(":disabled")).toBe(true);
		answer.resolve();
		await waitFor(() => expect(find(RELEASED)?.content.text.summary).toBe("Mine."));
		expect(held.writes.map(([, body]) => body)).toMatchObject([
			{ tag: `tag-of-${RELEASED}` },
			{ tag: "written-1" },
		]);
		await waitFor(() => expect(screen.queryByRole("button", { name: "Save mine" })).toBeNull());
	});

	it("loads the text of the other admin on request, with an entry that is new to this page", async () => {
		const { held, writeElsewhere } = serveCatalog();
		const { user, summary } = await openEntry(RELEASED);
		await user.type(summary, " Mine.");
		const { content } = catalogEntryByKey(RELEASED);
		writeElsewhere(RELEASED, {
			content: {
				...content,
				text: { ...content.text, summary: "Theirs." },
				helpedBy: ["a-new-practice"],
			},
		});
		writeElsewhere(WAITING, { key: "a-new-practice" });
		await user.click(screen.getByRole("button", { name: "Save" }));
		await user.click(await byRole("button", { name: "Load theirs" }));
		await waitFor(() => expect(summaryOf()).toBe("Theirs."));
		expect(screen.queryByText(/no longer in the catalog/u)).toBeNull();
		await user.type(screen.getByRole("textbox", { name: "Summary" }), " Mine.");
		await user.click(screen.getByRole("button", { name: "Save" }));
		await waitFor(() => expect(held.writes).toHaveLength(2));
		expect(held.writes[1]?.[1]).toMatchObject({ content: { helpedBy: ["a-new-practice"] } });
	});

	it("saves a text that the admin wrote before Undo gave the entry a new tag", async () => {
		const { find } = serveCatalog();
		const { user, summary } = await openEntry(RELEASED);
		await user.click(
			screen.getByRole("button", { name: "More actions for Limiting work to one thing" }),
		);
		await user.click(await byRole("menuitem", { name: "Exclude from workspaces" }));
		const undo = await byRole("button", { name: "Undo" });
		await user.type(summary, " Mine.");
		await user.click(undo);
		await waitFor(() => expect(find(RELEASED)?.offered).toBe(true));
		await byRole("button", { name: "Save" });
		await user.click(screen.getByRole("button", { name: "Save" }));
		await waitFor(() => expect(find(RELEASED)?.content.text.summary).toMatch(/ Mine\.$/u));
	});

	it("keeps the text of an entry that another admin deleted, and adds it again", async () => {
		const { held, find } = serveCatalog();
		const { user, router, summary } = await openEntry(OWN);
		await user.type(summary, " Mine.");
		held.entries = held.entries.filter(({ key }) => key !== OWN);
		// As when the admin comes back to the window.
		await router.options.context.queryClient.invalidateQueries();
		const again = await byRole("button", { name: "Add it again" });
		server.use(
			http.put(`${API}/entries/:key`, () => new HttpResponse(null, { status: 500 }), {
				once: true,
			}),
		);
		await user.click(again);
		await screen.findByText("We could not save this text");
		expect(summaryOf()).toMatch(/ Mine\.$/u);
		await user.click(await byRole("button", { name: "Add it again" }));
		await waitFor(() => expect(find(OWN)?.content.text.summary).toMatch(/ Mine\.$/u));
		expect(held.writes.at(-1)?.[1]).toMatchObject({ tag: null });
	});

	it("does not replace an entry that somebody added again first", async () => {
		const { held, writeElsewhere } = serveCatalog();
		const { user, summary } = await openEntry(OWN);
		await user.type(summary, " Mine.");
		held.entries = held.entries.filter(({ key }) => key !== OWN);
		await user.click(screen.getByRole("button", { name: "Save" }));
		const again = await byRole("button", { name: "Add it again" });
		writeElsewhere(OWN, {});
		await user.click(again);
		await byRole("button", { name: "Save mine" });
		expect(held.writes).toHaveLength(1);
		expect(summaryOf()).toMatch(/ Mine\.$/u);
	});

	it("keeps our text, and the new one waits no longer", async () => {
		const { held } = serveCatalog();
		const { user } = await openEntry(WAITING);
		await user.click(screen.getByRole("button", { name: "Keep ours" }));
		await waitFor(() => expect(screen.queryByRole("button", { name: "Keep ours" })).toBeNull());
		expect(held.writes).toStrictEqual([[`keep ${WAITING}`, `tag-of-${WAITING}`]]);
	});

	it("takes the new text after the admin said yes, and shows it", async () => {
		const { held } = serveCatalog();
		const { user } = await openEntry(WAITING);
		await user.click(screen.getByRole("button", { name: "Take the new text" }));
		const question = within(await byRole("alertdialog"));
		expect(held.writes).toStrictEqual([]);
		await user.click(question.getByRole("button", { name: "Take the new text" }));
		await waitFor(() => expect(summaryOf()).toMatch(/A reviewer follows the change/u));
		expect(held.writes).toStrictEqual([[`reset ${WAITING}`, `tag-of-${WAITING}`]]);
	});

	it("deletes an entry that was written here, and goes back to the catalog", async () => {
		const { held } = serveCatalog();
		const { user, router } = await openEntry(OWN);
		await user.click(screen.getByRole("button", { name: "More actions for Explaining decisions" }));
		await user.click(await byRole("menuitem", { name: "Delete competency" }));
		await user.click(
			within(await byRole("alertdialog")).getByRole("button", { name: "Delete competency" }),
		);
		await waitFor(() => expect(router.state.location.pathname).toBe(CATALOG));
		await byRole("searchbox", { name: "Search the catalog" });
		expect(held.writes).toStrictEqual([[`reset ${OWN}`, `tag-of-${OWN}`]]);
		await waitFor(() =>
			expect(
				screen.queryByRole("button", { name: "More actions for Explaining decisions" }),
			).toBeNull(),
		);
	});

	it("says that an entry does not load", async () => {
		serveCatalog();
		renderRouteAtWithRouter(`${CATALOG}/not-there`);
		await screen.findByText("We could not find this text", undefined, ROUTE_RENDER_WAIT);
	});
});
