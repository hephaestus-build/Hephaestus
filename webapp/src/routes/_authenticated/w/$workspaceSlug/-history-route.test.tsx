import { focusManager } from "@tanstack/react-query";
import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { afterEach, beforeAll, beforeEach, expect, it } from "vitest";

import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { OPENS_CONVERSATION } from "@/modules/platform/navigation/shared/open-confirmation";
import { loadRouteCode, renderRouteAt, ROUTE_RENDER_WAIT } from "@/test/router-harness";

const path = "/w/acme/history";
const OTHER = "7b0c9f6e-3d2a-4a51-9c1e-2f4f8a6b1d03";
beforeAll(async () => loadRouteCode(path), ROUTE_RENDER_WAIT.timeout);

/** The sidebar reads the tools too, and needs the lists of each. */
const tool = { types: [], placeKinds: [] };
const unavailable = () => HttpResponse.json({ status: 503 }, { status: 503 });

/** The notes as the server has them now. A test changes them as Hephaestus or a write would. */
let notes: { id: string; revision: number; own: boolean; text: string }[] = [];
/** What the page sent, in order. */
let sent: unknown[] = [];

beforeEach(() => {
	notes = [{ id: "n1", revision: 1, own: false, text: "Prefers one example over a list." }];
	sent = [];
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership())),
		http.get("*/workspaces/acme/mentoring/conversations/:conversation", () =>
			HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
		),
		http.get("*/workspaces/acme/activity", () =>
			HttpResponse.json({
				content: [
					{
						position: 1,
						at: "2026-12-30T09:00:00Z",
						source: "person",
						kind: "edited",
						conversation: OTHER,
					},
					{
						position: 2,
						at: "2026-12-31T09:00:00Z",
						source: "event",
						kind: "quiet",
						conversation: "main",
						reason: "The work changed while Hephaestus waited.",
					},
				],
			}),
		),
		http.get("*/workspaces/acme/notes", () => HttpResponse.json(notes)),
		http.get("*/workspaces/acme/mentoring/conversations", () =>
			HttpResponse.json([
				{ id: "main", archived: false },
				{ id: OTHER, archived: false },
				{ id: `thread:${OTHER}`, archived: false },
			]),
		),
		http.get("*/workspaces/acme/tools", () =>
			HttpResponse.json([
				{ ...tool, key: "GITHUB", name: "GitHub", connected: true },
				{ ...tool, key: "OUTLINE", name: "Outline", connected: false },
			]),
		),
	);
});

afterEach(() => focusManager.setFocused(undefined));

async function open(tab?: string) {
	renderRouteAt(path);
	const user = userEvent.setup();
	await screen.findByRole("heading", { name: "History" }, ROUTE_RENDER_WAIT);
	if (tab !== undefined) {
		await user.click(screen.getByRole("tab", { name: tab }));
	}
	return user;
}

it("lists what happened with the newest line first, and leads to the conversation", async () => {
	await open();
	const rows = within(
		await screen.findByRole("list", { name: "Activity, newest first" }),
	).getAllByRole("listitem");
	expect(rows.map((row) => row.textContent)).toStrictEqual([
		expect.stringMatching(
			/^Hephaestus sent no message.*The work changed while Hephaestus waited\./u,
		),
		expect.stringMatching(/^You edited a message/u),
	]);
	expect(
		screen
			.getAllByRole("link", { name: "Open conversation" })
			.map((link) => link.getAttribute("href")),
	).toStrictEqual([
		"/w/acme/conversation?conversation=main",
		`/w/acme/conversation?conversation=${OTHER}`,
	]);
	const back = screen.getByRole("link", { name: "Back to Conversation" });
	expect(back.getAttribute("href")).toBe("/w/acme/conversation");
	// The conversation marks its answers read when it loads, so each link to it carries the question.
	expect(
		[back, ...screen.getAllByRole("link", { name: "Open conversation" })].map(
			(link) => link.dataset.agentConfirm,
		),
	).toStrictEqual([OPENS_CONVERSATION, OPENS_CONVERSATION, OPENS_CONVERSATION]);
});

it("says that the activity could not load and reads it again from Retry", async () => {
	server.use(http.get("*/workspaces/acme/activity", unavailable, { once: true }));
	const user = await open();
	await screen.findByText("We could not load your activity");
	expect(screen.queryByRole("list", { name: "Activity, newest first" })).toBeNull();
	await user.click(screen.getByRole("button", { name: "Retry" }));
	await screen.findByRole("list", { name: "Activity, newest first" });
	expect(screen.queryByText("We could not load your activity")).toBeNull();
});

it("saves new text for a note with the revision that the page read", async () => {
	server.use(
		http.put("*/workspaces/acme/notes/:id", async ({ params, request }) => {
			const body = await request.json();
			sent.push({ id: params.id, body });
			notes = [{ id: "n1", revision: 2, own: true, text: "Prefers two examples." }];
			return HttpResponse.json({ position: 9 });
		}),
	);
	const user = await open("Notes");
	await user.click(await screen.findByRole("button", { name: "Edit note 1" }));
	const text = screen.getByRole("textbox", { name: "Note" });
	await user.clear(text);
	await user.type(text, "Prefers two examples.");
	await user.click(screen.getByRole("button", { name: "Save note" }));
	await waitFor(() => expect(screen.queryByRole("textbox")).toBeNull());
	expect(sent).toStrictEqual([
		{ id: "n1", body: { text: "Prefers two examples.", expectedRevision: 1 } },
	]);
	expect(
		within(screen.getByRole("list", { name: "Notes" })).getByRole("listitem").textContent,
	).toMatch(/^Prefers two examples\.Written by you/u);
});

it("keeps the reader's words when the note changed meanwhile, and shows what it says now", async () => {
	server.use(
		http.put("*/workspaces/acme/notes/:id", async ({ request }) => {
			sent.push(await request.json());
			notes = [{ id: "n1", revision: 3, own: true, text: "Mine." }];
			return HttpResponse.json({ position: 9 });
		}),
	);
	server.use(
		http.put(
			"*/workspaces/acme/notes/:id",
			async ({ request }) => {
				sent.push(await request.json());
				// Hephaestus wrote the note again after the page read it.
				notes = [{ id: "n1", revision: 2, own: false, text: "Prefers short answers." }];
				return HttpResponse.json({ status: 409 }, { status: 409 });
			},
			{ once: true },
		),
	);
	const user = await open("Notes");
	await user.click(await screen.findByRole("button", { name: "Edit note 1" }));
	const text = screen.getByRole("textbox", { name: "Note" });
	await user.clear(text);
	await user.type(text, "Mine.");
	await user.click(screen.getByRole("button", { name: "Save note" }));
	await screen.findByText("This note changed while you edited it");
	screen.getByText(/It now says: “Prefers short answers\.”/u);
	// One message for one refusal, and none that tells the reader to reload the page over their words.
	expect(screen.queryByText("We could not save your note")).toBeNull();
	expect(text).toHaveProperty("value", "Mine.");
	await user.click(screen.getByRole("button", { name: "Save note" }));
	await waitFor(() => expect(screen.queryByRole("textbox")).toBeNull());
	expect(sent).toStrictEqual([
		{ text: "Mine.", expectedRevision: 1 },
		{ text: "Mine.", expectedRevision: 2 },
	]);
});

it("adds a note under a new id, without a revision", async () => {
	server.use(
		http.put("*/workspaces/acme/notes/:id", async ({ params, request }) => {
			sent.push(String(params.id), await request.json());
			return HttpResponse.json({ position: 9 });
		}),
	);
	const user = await open("Notes");
	await user.click(await screen.findByRole("button", { name: "Add note" }));
	await user.type(screen.getByRole("textbox", { name: "New note" }), "Ask before a rewrite.");
	await user.click(screen.getByRole("button", { name: "Save note" }));
	await waitFor(() => expect(sent).toHaveLength(2));
	expect(sent[0]).toMatch(/^[\da-f-]{36}$/u);
	expect(sent[1]).toStrictEqual({ text: "Ask before a rewrite." });
});

it("saves a new note again under the same id, so that a lost answer cannot add it twice", async () => {
	server.use(
		http.put("*/workspaces/acme/notes/:id", ({ params }) => {
			sent.push(String(params.id));
			return unavailable();
		}),
	);
	const user = await open("Notes");
	await user.click(await screen.findByRole("button", { name: "Add note" }));
	await user.type(screen.getByRole("textbox", { name: "New note" }), "Ask before a rewrite.");
	await user.click(screen.getByRole("button", { name: "Save note" }));
	await screen.findByText("We could not save your note");
	await user.click(screen.getByRole("button", { name: "Save note" }));
	await waitFor(() => expect(sent).toHaveLength(2));
	expect(sent[1]).toBe(sent[0]);
});

it("reads the notes again when the reader opens their tab", async () => {
	const user = await open("Notes");
	await screen.findByText("Prefers one example over a list.");
	await user.click(screen.getByRole("tab", { name: "Tools" }));
	// Hephaestus wrote a note while the reader was on another tab.
	notes = [...notes, { id: "n2", revision: 1, own: false, text: "Works on the payments service." }];
	await user.click(screen.getByRole("tab", { name: "Notes" }));
	await screen.findByText("Works on the payments service.");
});

it("deletes a note only after the reader confirms, and says when that fails", async () => {
	const asked = ({ params, request }: { params: { id?: unknown }; request: Request }) =>
		sent.push(`${String(params.id)}?${new URL(request.url).searchParams.toString()}`);
	server.use(
		http.delete("*/workspaces/acme/notes/:id", (call) => {
			asked(call);
			notes = [];
			return HttpResponse.json({ position: 9 });
		}),
	);
	server.use(
		http.delete(
			"*/workspaces/acme/notes/:id",
			(call) => {
				asked(call);
				return unavailable();
			},
			{ once: true },
		),
	);
	const user = await open("Notes");
	await user.click(await screen.findByRole("button", { name: "Delete note 1" }));
	const dialog = within(await screen.findByRole("alertdialog", { name: "Delete this note?" }));
	expect(sent).toStrictEqual([]);
	await user.click(dialog.getByRole("button", { name: "Delete note" }));
	await screen.findByText("We could not delete your note");
	screen.getByText("Prefers one example over a list.");

	await user.click(screen.getByRole("button", { name: "Delete note 1" }));
	await user.click(
		within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Delete note" }),
	);
	await screen.findByText("No notes yet");
	expect(sent).toStrictEqual(["n1?expectedRevision=1", "n1?expectedRevision=1"]);
});

/** The next read of the notes fails, as it does while the server is down. */
const nextNotesReadFails = () =>
	server.use(http.get("*/workspaces/acme/notes", unavailable, { once: true }));

it("keeps the words and says that the save failed when the notes cannot be read again either", async () => {
	server.use(
		http.put("*/workspaces/acme/notes/:id", () => {
			nextNotesReadFails();
			return unavailable();
		}),
	);
	const user = await open("Notes");
	await user.click(await screen.findByRole("button", { name: "Edit note 1" }));
	await user.type(screen.getByRole("textbox", { name: "Note" }), " Always.");
	await user.click(screen.getByRole("button", { name: "Save note" }));
	await screen.findByText("We could not save your note");
	await screen.findByText("Couldn’t refresh your notes");
	expect(screen.getByRole("textbox", { name: "Note" })).toHaveProperty(
		"value",
		"Prefers one example over a list. Always.",
	);
	expect(screen.queryByText("We could not load your notes")).toBeNull();

	// The failure belongs to the form that sent the text, not to the next one.
	await user.click(screen.getByRole("button", { name: "Cancel" }));
	await user.click(screen.getByRole("button", { name: "Edit note 1" }));
	expect(screen.getByRole("textbox", { name: "Note" })).toHaveProperty(
		"value",
		"Prefers one example over a list.",
	);
	expect(screen.queryByText("We could not save your note")).toBeNull();
});

it("keeps the words of a note that was deleted meanwhile, and saves them as a new note", async () => {
	server.use(
		http.put("*/workspaces/acme/notes/:id", async ({ params, request }) => {
			sent.push(String(params.id), await request.json());
			return HttpResponse.json({ position: 9 });
		}),
	);
	server.use(
		http.put(
			"*/workspaces/acme/notes/:id",
			() => {
				notes = [];
				return HttpResponse.json({ status: 409 }, { status: 409 });
			},
			{ once: true },
		),
	);
	const user = await open("Notes");
	await user.click(await screen.findByRole("button", { name: "Edit note 1" }));
	await user.type(screen.getByRole("textbox", { name: "Note" }), " Always.");
	await user.click(screen.getByRole("button", { name: "Save note" }));
	await screen.findByText("This note was deleted while you edited it");
	screen.getByText("Save keeps your words as a new note.");
	expect(screen.queryByText("We could not save your note")).toBeNull();
	expect(screen.getByRole("textbox", { name: "Note" })).toHaveProperty(
		"value",
		"Prefers one example over a list. Always.",
	);

	await user.click(screen.getByRole("button", { name: "Save note" }));
	await waitFor(() => expect(screen.queryByRole("textbox")).toBeNull());
	expect(sent[0]).toMatch(/^[\da-f-]{36}$/u);
	expect(sent[1]).toStrictEqual({ text: "Prefers one example over a list. Always." });
});

it("says that a change is saved when the list cannot show it yet", async () => {
	server.use(
		http.put("*/workspaces/acme/notes/:id", () => {
			notes = [{ id: "n1", revision: 2, own: true, text: "Prefers two examples." }];
			nextNotesReadFails();
			return HttpResponse.json({ position: 9 });
		}),
	);
	const user = await open("Notes");
	await user.click(await screen.findByRole("button", { name: "Edit note 1" }));
	const text = screen.getByRole("textbox", { name: "Note" });
	await user.clear(text);
	await user.type(text, "Prefers two examples.");
	await user.click(screen.getByRole("button", { name: "Save note" }));
	await screen.findByText("Your change is saved, but this list does not show it yet");
	expect(screen.queryByRole("textbox")).toBeNull();
	screen.getByText("Prefers one example over a list.");

	await user.click(screen.getByRole("button", { name: "Retry" }));
	await screen.findByText("Prefers two examples.");
	expect(screen.queryByText(/this list does not show it yet/u)).toBeNull();

	// The list has the change now, so a later failed read is only a failed read.
	nextNotesReadFails();
	focusManager.setFocused(false);
	focusManager.setFocused(true);
	await screen.findByText("Couldn’t refresh your notes");
});

it("says only that the notes did not refresh when no change is missing from them", async () => {
	const user = await open("Notes");
	await screen.findByRole("button", { name: "Edit note 1" });
	nextNotesReadFails();
	// The reader comes back to the tab of the browser, and the page reads its data again.
	focusManager.setFocused(false);
	focusManager.setFocused(true);
	await screen.findByText("Couldn’t refresh your notes");
	screen.getByText("Prefers one example over a list.");
	await user.click(screen.getByRole("button", { name: "Retry" }));
	await waitFor(() => expect(screen.queryByText("Couldn’t refresh your notes")).toBeNull());
});

it("keeps a note that the reader is writing while another tab is open", async () => {
	const user = await open("Notes");
	await user.click(await screen.findByRole("button", { name: "Add note" }));
	await user.type(screen.getByRole("textbox", { name: "New note" }), "Ask before a rewrite.");
	await user.click(screen.getByRole("tab", { name: "Tools" }));
	await screen.findByRole("list", { name: "Connected tools" });
	await user.click(screen.getByRole("tab", { name: "Notes" }));
	expect(screen.getByRole("textbox", { name: "New note" })).toHaveProperty(
		"value",
		"Ask before a rewrite.",
	);
});

it("lists the conversations without their threads, archives one and searches the messages", async () => {
	server.use(
		http.patch("*/workspaces/acme/mentoring/conversations/:id", async ({ params, request }) => {
			sent.push({ id: params.id, body: await request.json() });
			return HttpResponse.json({ position: 9 });
		}),
		http.get("*/workspaces/acme/mentoring/messages", ({ request }) => {
			sent.push(new URL(request.url).searchParams.get("query"));
			return HttpResponse.json({
				content: [
					{
						at: "2026-12-31T09:00:00Z",
						conversation: "main",
						roomId: "main",
						entryId: "a3f1c2d4-5b6e-4f70-8a91-b2c3d4e5f601",
					},
				],
			});
		}),
	);
	const user = await open("Conversations");
	const list = within(await screen.findByRole("list", { name: "Conversations" }));
	expect(list.getAllByRole("listitem")).toHaveLength(2);
	await user.click(list.getByRole("button", { name: "Archive Conversation 2" }));
	await waitFor(() => expect(sent).toStrictEqual([{ id: OTHER, body: { archived: true } }]));

	await user.type(screen.getByRole("searchbox", { name: "Search your messages" }), "flaky{Enter}");
	const results = within(await screen.findByRole("region", { name: "Search results" }));
	await waitFor(() =>
		expect(results.getByRole("status").textContent).toBe(
			"1 message with “flaky”. Open one to read it.",
		),
	);
	expect(sent.at(-1)).toBe("flaky");
	expect(results.getByRole("link").getAttribute("href")).toBe(
		"/w/acme/conversation?conversation=main&entry=a3f1c2d4-5b6e-4f70-8a91-b2c3d4e5f601",
	);
	await user.click(results.getByRole("button", { name: "Close results" }));
	expect(screen.queryByRole("region", { name: "Search results" })).toBeNull();
});

it("shows only the tools that the reader's access covers", async () => {
	await open("Tools");
	const list = within(await screen.findByRole("list", { name: "Connected tools" }));
	expect(list.getAllByRole("listitem").map((row) => row.textContent)).toStrictEqual(["GitHub"]);
});
