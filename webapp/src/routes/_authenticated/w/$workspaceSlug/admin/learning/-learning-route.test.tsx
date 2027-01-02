import { focusManager } from "@tanstack/react-query";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it, vi } from "vitest";

import type {
	ChangeKeysRequest,
	CreateLearningEntryRequest,
	LearningContent,
	LearningDraft,
	ManagedLearningEntry,
	PublishLearningDraftRequest,
	SaveLearningDraftRequest,
	SetLearningStateRequest,
} from "@/api/types.gen";
import {
	catalogItems,
	entryByKey,
	entryVersions,
	managedEntries,
	offeredPractice,
	otherAdmin,
	practiceText,
	releases,
} from "@/areas/learning/material/manage/learning-fixtures";
import { problemType, type ProblemTypeSlug } from "@/lib/problem-detail";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";

const MANAGE = "/w/acme/admin/learning";
const API = "*/workspaces/acme/learning";
/** In use, with a draft at revision 3 and version 3. */
const WITH_DRAFT = "keep-each-commit-to-one-logical-change";
/** In use, without a draft, with version 3. */
const PUBLISHED = "keep-the-issue-to-one-concern";

beforeAll(
	async () =>
		loadRouteCode(
			MANAGE,
			`${MANAGE}/entries/${PUBLISHED}`,
			`${MANAGE}/catalog`,
			`${MANAGE}/releases`,
		),
	ROUTE_RENDER_WAIT.timeout,
);

const refused = (slug: ProblemTypeSlug, rest: object = {}) =>
	HttpResponse.json(
		{ type: problemType(slug), title: "Conflict", status: 409, ...rest },
		{ status: 409 },
	);

/** The learning of one workspace as the server holds it. A test changes it to play another admin. */
function serve() {
	const held = {
		entries: managedEntries.map(({ namedBy: _namedBy, ...entry }): ManagedLearningEntry => entry),
		drafts: new Map<string, LearningDraft>([
			[
				WITH_DRAFT,
				{
					...practiceText,
					revision: 3,
					updatedAt: new Date("2027-01-02T09:00:00Z"),
					updatedBy: null,
				},
			],
		]),
		published: new Map<string, LearningContent>(),
		draftReads: 0,
		listReads: 0,
		/** A test holds the read of a draft open to stand between two answers. */
		draftGate: Promise.resolve(),
		/** Every write, with its body or its query. */
		writes: [] as [string, unknown][],
	};
	const textOf = (key: string): LearningContent =>
		held.published.get(key) ?? {
			...practiceText,
			name: entryOf(key).name,
			pictures: [],
			page: "Text.",
		};
	const entryOf = (key: string) => {
		const found = held.entries.find((entry) => entry.key === key);
		if (found === undefined) {
			throw new Error(`The server has no entry ${key}`);
		}
		return found;
	};
	const change = (key: string, rest: Partial<ManagedLearningEntry>) => {
		held.entries = held.entries.map((entry) => (entry.key === key ? { ...entry, ...rest } : entry));
	};
	const keep = (key: string, content: LearningContent, revision: number, by = otherAdmin) => {
		const draft = {
			...content,
			revision,
			updatedAt: new Date("2027-01-02T10:00:00Z"),
			updatedBy: by,
		};
		held.drafts.set(key, draft);
		change(key, {
			draft: { revision, updatedAt: draft.updatedAt, updatedBy: by },
		});
		return draft;
	};
	const answer = (key: string) => {
		const entry = entryOf(key);
		return HttpResponse.json({
			...textOf(key),
			key,
			kind: entry.kind,
			state: entry.state,
			icon: null,
			color: null,
			material: [],
			competencies: [],
			version: entry.currentVersion,
			publishedAt: "2027-01-02T10:00:00Z",
		});
	};
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme", () => HttpResponse.json(workspaceListItem("acme"))),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
		http.get(`${API}/entries`, () => {
			held.listReads += 1;
			return HttpResponse.json(held.entries);
		}),
		http.post<never, CreateLearningEntryRequest>(`${API}/entries`, async ({ request }) => {
			const body = await request.json();
			held.writes.push(["create", body]);
			held.entries = [
				...held.entries,
				{
					...entryOf(PUBLISHED),
					key: body.key,
					name: body.content.name,
					state: "DRAFT",
					origin: "OWN",
					currentVersion: null,
					competencies: [],
				},
			];
			keep(body.key, body.content, 7);
			return new HttpResponse(null, { status: 201 });
		}),
		http.get<{ key: string }>(`${API}/entries/:key/draft`, async ({ params }) => {
			held.draftReads += 1;
			await held.draftGate;
			const draft = held.drafts.get(params.key);
			return draft === undefined
				? HttpResponse.json({ title: "Not Found", status: 404 }, { status: 404 })
				: HttpResponse.json(draft);
		}),
		http.put<{ key: string }, SaveLearningDraftRequest>(
			`${API}/entries/:key/draft`,
			async ({ params: { key }, request }) => {
				const body = await request.json();
				held.writes.push(["save", body]);
				const draft = held.drafts.get(key);
				if ((draft?.revision ?? null) !== body.expectedRevision) {
					return refused("changed-since-shown", {
						reason: draft === undefined ? "GONE" : "CHANGED",
						updatedBy: draft?.updatedBy,
						updatedAt: draft?.updatedAt,
					});
				}
				if (draft === undefined && entryOf(key).currentVersion !== body.currentVersion) {
					return refused("changed-since-shown");
				}
				return HttpResponse.json(keep(key, body.content, (draft?.revision ?? 0) + 1));
			},
		),
		http.delete<{ key: string }>(`${API}/entries/:key/draft`, ({ params: { key }, request }) => {
			held.writes.push(["discard", new URL(request.url).search]);
			held.drafts.delete(key);
			change(key, { draft: null });
			return new HttpResponse(null, { status: 204 });
		}),
		http.post<{ key: string }, PublishLearningDraftRequest>(
			`${API}/entries/:key/draft/publish`,
			async ({ params: { key }, request }) => {
				const body = await request.json();
				held.writes.push(["publish", body]);
				const draft = held.drafts.get(key);
				if (draft?.revision !== body.expectedRevision) {
					return refused("changed-since-shown", { reason: "GONE" });
				}
				if (draft.page?.includes("<script>") === true) {
					return HttpResponse.json(
						{ status: 400, title: "Invalid request", detail: "The page holds HTML. Remove it." },
						{ status: 400 },
					);
				}
				const { name, summary, page, pictures } = draft;
				held.published.set(key, { name, summary, page, pictures });
				held.drafts.delete(key);
				change(key, {
					draft: null,
					name,
					state: "ACTIVE",
					currentVersion: (entryOf(key).currentVersion ?? 0) + 1,
				});
				return answer(key);
			},
		),
		http.get(`${API}/entries/:key/versions`, () => HttpResponse.json(entryVersions)),
		http.get<{ key: string; number: string }>(
			`${API}/entries/:key/versions/:number`,
			({ params: { key, number } }) =>
				HttpResponse.json({ ...textOf(key), number: Number(number) }),
		),
		http.post<{ key: string; number: string }>(
			`${API}/entries/:key/versions/:number/use`,
			async ({ params: { key, number }, request }) => {
				held.writes.push([`use ${number}`, await request.json()]);
				held.published.set(key, { ...textOf(key), summary: "The earlier summary." });
				change(key, { currentVersion: Number(number) });
				return answer(key);
			},
		),
		http.patch<{ key: string }, SetLearningStateRequest>(
			`${API}/entries/:key/state`,
			async ({ params: { key }, request }) => {
				const { state } = await request.json();
				held.writes.push([`state of ${key}`, state]);
				change(key, { state });
				return new HttpResponse(null, { status: 204 });
			},
		),
		http.put<never, ChangeKeysRequest>(`${API}/competencies/order`, async ({ request }) => {
			held.writes.push(["order", await request.json()]);
			return new HttpResponse(null, { status: 204 });
		}),
		http.delete<{ key: string }>(`${API}/entries/:key`, ({ params: { key }, request }) => {
			held.writes.push(["delete", new URL(request.url).search]);
			held.entries = held.entries.filter((entry) => entry.key !== key);
			return new HttpResponse(null, { status: 204 });
		}),
		http.get(`${API}/catalog`, () => HttpResponse.json(catalogItems)),
		http.get(`${API}/releases`, () => HttpResponse.json(releases)),
	);
	return { held, change, keep };
}

const byRole = async (...query: Parameters<typeof screen.findByRole>) =>
	screen.findByRole(query[0], query[1], ROUTE_RENDER_WAIT);

const openEntry = async (key: string) => {
	const user = userEvent.setup();
	const { router } = renderRouteAtWithRouter(`${MANAGE}/entries/${key}`);
	return { user, router, summary: await byRole("textbox", { name: "Summary" }) };
};

/** The admin comes back to the tab, so the page reads again what it shows. */
function comeBack() {
	act(() => {
		focusManager.setFocused(false);
		focusManager.setFocused(true);
	});
	focusManager.setFocused(undefined);
}

const valueOf = (control: HTMLElement) => {
	if (!(control instanceof HTMLTextAreaElement || control instanceof HTMLInputElement)) {
		throw new TypeError("Not a text field");
	}
	return control.value;
};

describe("an admin writes the text of a practice", () => {
	it("starts a draft from the version in use, then publishes that draft", async () => {
		const { held } = serve();
		const { user, summary } = await openEntry(PUBLISHED);
		await user.clear(summary);
		await user.type(summary, "One issue, one thing.");
		await user.click(screen.getByRole("button", { name: "Save draft" }));
		await screen.findByText(/Members see the published text until you publish this one/u);

		await user.click(screen.getByRole("button", { name: "Publish" }));
		await screen.findByText("Members see this text.");

		expect(held.writes).toMatchObject([
			[
				"save",
				{
					content: { summary: "One issue, one thing." },
					expectedRevision: null,
					currentVersion: 3,
				},
			],
			["publish", { expectedRevision: 1 }],
		]);
		expect(valueOf(screen.getByRole("textbox", { name: "Summary" }))).toBe("One issue, one thing.");
	});

	it("keeps what the admin writes when another admin starts a draft, and saves it over theirs on request", async () => {
		const { held, keep } = serve();
		const { user, summary } = await openEntry(PUBLISHED);
		await user.clear(summary);
		await user.type(summary, "Mine.");

		keep(PUBLISHED, { ...practiceText, summary: "Theirs." }, 5);
		comeBack();
		await waitFor(() => expect(held.draftReads).toBe(1));
		expect(valueOf(screen.getByRole("textbox", { name: "Summary" }))).toBe("Mine.");

		await user.click(screen.getByRole("button", { name: "Save draft" }));
		await screen.findByText(/Grace Hopper saved this draft/u);
		expect(valueOf(screen.getByRole("textbox", { name: "Summary" }))).toBe("Mine.");

		await user.click(screen.getByRole("button", { name: "Save mine" }));
		await screen.findByText(/Members see the published text until you publish this one/u);
		expect(held.writes.map(([, body]) => body)).toStrictEqual([
			expect.objectContaining({ expectedRevision: null, currentVersion: 3 }),
			expect.objectContaining({ expectedRevision: 5, currentVersion: null }),
		]);
		expect(held.drafts.get(PUBLISHED)?.summary).toBe("Mine.");
	});

	it("does not save over a draft that the list names and the page does not show yet", async () => {
		const { held, keep } = serve();
		const { user, summary } = await openEntry(PUBLISHED);
		const theirs = deferred();
		held.draftGate = theirs.promise;
		keep(PUBLISHED, { ...practiceText, summary: "Theirs." }, 5);
		comeBack();
		await waitFor(() => expect(held.listReads).toBe(2));
		await waitFor(() => expect(held.draftReads).toBe(1));

		await user.type(summary, " And mine.");
		await user.click(screen.getByRole("button", { name: "Save draft" }));
		await screen.findByText(/Grace Hopper saved this draft/u);
		theirs.resolve();

		expect(held.writes).toMatchObject([["save", { expectedRevision: null, currentVersion: 3 }]]);
		expect(held.drafts.get(PUBLISHED)?.summary).toBe("Theirs.");
	});

	it("loads the text of the other admin on request", async () => {
		const { keep } = serve();
		const { user, summary } = await openEntry(WITH_DRAFT);
		await user.type(summary, " And mine.");
		keep(WITH_DRAFT, { ...practiceText, summary: "Theirs." }, 4);

		await user.click(screen.getByRole("button", { name: "Save draft" }));
		await user.click(await byRole("button", { name: "Load theirs" }));
		await waitFor(() =>
			expect(valueOf(screen.getByRole("textbox", { name: "Summary" }))).toBe("Theirs."),
		);
		expect(screen.queryByRole("button", { name: "Load theirs" })).toBeNull();
	});

	it("keeps the saved draft when the server refuses to publish it, and says why", async () => {
		const { held } = serve();
		const { user } = await openEntry(WITH_DRAFT);
		await user.type(screen.getByRole("textbox", { name: "Page" }), "<script>");
		await user.click(screen.getByRole("button", { name: "Publish" }));

		await screen.findByText("This text is not published");
		screen.getByText("The page holds HTML. Remove it.");
		expect(held.writes.map(([name]) => name)).toStrictEqual(["save", "publish"]);
		// The second try sends the draft that the server has, and not the text again.
		await user.click(screen.getByRole("button", { name: "Publish" }));
		await waitFor(() => expect(held.writes).toHaveLength(3));
		expect(held.writes.at(-1)).toStrictEqual(["publish", { expectedRevision: 4 }]);
	});

	it("shows the published text after the draft is discarded", async () => {
		const { held } = serve();
		const { user } = await openEntry(WITH_DRAFT);
		await user.click(screen.getByRole("button", { name: "Discard draft" }));
		const question = await byRole("alertdialog");
		await user.click(within(question).getByRole("button", { name: "Discard draft" }));

		await screen.findByText("Members see this text.");
		expect(held.writes).toStrictEqual([["discard", "?revision=3"]]);
		expect(valueOf(screen.getByRole("textbox", { name: "Page" }))).toBe("Text.");
	});

	it("does not show a discarded draft again when another admin starts the next one", async () => {
		const { held, keep } = serve();
		const { user } = await openEntry(WITH_DRAFT);
		await user.click(screen.getByRole("button", { name: "Discard draft" }));
		await user.click(
			within(await byRole("alertdialog")).getByRole("button", { name: "Discard draft" }),
		);
		await screen.findByText("Members see this text.");
		await waitFor(() => expect(held.listReads).toBe(2));

		const theirs = deferred();
		held.draftGate = theirs.promise;
		keep(WITH_DRAFT, { ...practiceText, page: "Theirs." }, 9);
		const readsBefore = held.draftReads;
		comeBack();
		await waitFor(() => expect(held.draftReads).toBe(readsBefore + 1));
		expect(valueOf(screen.getByRole("textbox", { name: "Page" }))).toBe("Text.");

		theirs.resolve();
		await waitFor(() =>
			expect(valueOf(screen.getByRole("textbox", { name: "Page" }))).toBe("Theirs."),
		);
	});

	it("puts an earlier version in use with the version that the admin saw", async () => {
		const { held } = serve();
		const { user } = await openEntry(PUBLISHED);
		await user.click(await byRole("button", { name: /^Use this version ?2$/u }));
		await waitFor(() =>
			expect(valueOf(screen.getByRole("textbox", { name: "Summary" }))).toBe(
				"The earlier summary.",
			),
		);
		expect(held.writes).toStrictEqual([["use 2", { currentVersion: 3 }]]);
	});

	it("says that an entry is gone", async () => {
		serve();
		renderRouteAtWithRouter(`${MANAGE}/entries/no-such-practice`);
		await screen.findByText(/could not find/iu, undefined, ROUTE_RENDER_WAIT);
	});
});

const askToDelete = async (user: ReturnType<typeof userEvent.setup>, name: string) => {
	await user.click(await byRole("button", { name: `More actions for ${name}` }));
	await user.click(await byRole("menuitem", { name: "Delete" }));
	return byRole("alertdialog", { name: `Delete “${name}”?` });
};

describe("an admin deletes a competency or a practice", () => {
	it("sends the version and the draft that the admin saw, and leaves the page", async () => {
		const { held } = serve();
		const { user, router, summary } = await openEntry(WITH_DRAFT);
		// Nobody asks about these words after the yes to the delete.
		await user.type(summary, " More.");
		const question = await askToDelete(user, entryByKey(WITH_DRAFT).name);
		await user.click(within(question).getByRole("button", { name: /^Delete/u }));

		await waitFor(() => expect(router.state.location.pathname).toBe(MANAGE));
		expect(held.writes).toStrictEqual([["delete", "?currentVersion=3&draftRevision=3"]]);
	});

	it("says that something names it now, and deletes nothing", async () => {
		serve();
		server.use(http.delete(`${API}/entries/:key`, () => refused("learning-entry-in-use")));
		const user = userEvent.setup();
		renderRouteAtWithRouter(MANAGE);
		const question = await askToDelete(user, "Ask early when you are stuck");
		await user.click(within(question).getByRole("button", { name: /^Delete/u }));
		await within(question).findByText("This practice cannot be deleted");
	});
});

describe("an admin keeps the list", () => {
	it("archives a practice, and Undo brings it back", async () => {
		const { held } = serve();
		const user = userEvent.setup();
		renderRouteAtWithRouter(MANAGE);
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
		const { held } = serve();
		const user = userEvent.setup();
		renderRouteAtWithRouter(MANAGE);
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
	});

	it("creates a practice and opens its page", async () => {
		const { held } = serve();
		const user = userEvent.setup();
		const { router } = renderRouteAtWithRouter(MANAGE);
		await user.click(await byRole("button", { name: "New practice" }));
		await user.type(await byRole("textbox", { name: "Name" }), "Review in pairs");
		await user.click(screen.getByRole("button", { name: "Create practice" }));

		await waitFor(() =>
			expect(router.state.location.pathname).toBe(`${MANAGE}/entries/review-in-pairs`),
		);
		await byRole("heading", { name: "Review in pairs" });
		expect(held.writes).toStrictEqual([
			[
				"create",
				{
					kind: "PRACTICE",
					key: "review-in-pairs",
					competencies: [],
					icon: null,
					color: null,
					content: { name: "Review in pairs", summary: "", page: null, pictures: [] },
				},
			],
		]);
	});
});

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
		serve();
		const tags: unknown[] = [];
		const tagNow = vi.fn(() => "first");
		server.use(
			http.get(`${API}/catalog/:key`, () =>
				HttpResponse.json({ ...offeredPractice, offeredTag: tagNow() }),
			),
			http.post<never, { offeredTag: string }>(`${API}/catalog/:key`, async ({ request }) => {
				const sent = await request.json();
				tags.push(sent.offeredTag);
				return refused("changed-since-shown");
			}),
		);
		const { user, sheet } = await openText();
		const take = await within(sheet).findByRole("button", { name: "Take" });
		tagNow.mockReturnValue("second");
		await user.click(take);
		await within(sheet).findByRole("alert");
		expect(tags).toStrictEqual(["first"]);
	});
});

describe("an admin decides about a new text of the catalog", () => {
	it("opens the entry that the address names and sends what the admin compared", async () => {
		serve();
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
