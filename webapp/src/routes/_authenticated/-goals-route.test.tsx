import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, expect, it } from "vitest";

import type { Profile } from "@/api/types.gen";
import { problemType } from "@/lib/problem-detail";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

const PROFILE = "*/user/profile";
const note = { id: "note", revision: 5, text: "I know databases." };
const EMPTY: Profile = { preferences: [] };

let held: Profile;
let sent: { method: string; path: string; body: unknown }[];

/** The server takes each change, records it, and answers with `next`. */
function takes(next: Profile) {
	server.use(
		http.all(`${PROFILE}/*`, async ({ request }) => {
			const url = new URL(request.url);
			const text = await request.text();
			sent.push({
				method: request.method,
				path: url.pathname.split("/profile")[1] + url.search,
				body: text === "" ? undefined : JSON.parse(text),
			});
			held = next;
			return HttpResponse.json(next);
		}),
	);
}

function refuses(status: number, body: object = {}) {
	server.use(http.all(`${PROFILE}/*`, () => HttpResponse.json({ status, ...body }, { status })));
}

async function openPage() {
	const user = userEvent.setup();
	renderRouteAt("/goals");
	await screen.findByRole("heading", { name: "About you" }, ROUTE_RENDER_WAIT);
	return user;
}

async function writeIn(user: ReturnType<typeof userEvent.setup>, words: string) {
	const dialog = within(await screen.findByRole("dialog"));
	await user.clear(dialog.getByRole("textbox"));
	await user.type(dialog.getByRole("textbox"), words);
	await user.click(dialog.getByRole("button", { name: "Save" }));
}

beforeAll(async () => loadRouteCode("/goals"), ROUTE_RENDER_WAIT.timeout);
beforeEach(() => {
	held = EMPTY;
	sent = [];
	server.use(
		// The page needs no workspace: the account has none.
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get("*/user/plans/goals", () => HttpResponse.json([])),
		http.get(PROFILE, () => HttpResponse.json(held)),
	);
});

it.each([
	["Add preference", { method: "PUT", path: "/preferences", body: { words: "Mine." } }],
	["Add note", { method: "POST", path: "/notes", body: { text: "Mine." } }],
])("saves a first text with %s", async (button, request) => {
	takes({ ...EMPTY, note: { id: "note", revision: 1, text: "Saved." } });
	const user = await openPage();
	await user.click(await screen.findByRole("button", { name: button }));
	await writeIn(user, "Mine.");
	await screen.findByText("Saved.");
	expect(sent).toStrictEqual([request]);
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
});

it("changes each saved text at its revision", async () => {
	held = {
		preferences: [{ id: "one", onKind: "practice", onId: "tests", words: "Only what is missing." }],
		note,
	};
	takes(held);
	const user = await openPage();
	await user.click(await screen.findByRole("button", { name: "Edit Only what is missing." }));
	await writeIn(user, "New.");
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	await user.click(screen.getByRole("button", { name: "Edit your note" }));
	await writeIn(user, "New.");

	await waitFor(() =>
		expect(sent).toStrictEqual([
			{
				method: "PUT",
				path: "/preferences",
				body: { onKind: "practice", onId: "tests", words: "New." },
			},
			{ method: "PUT", path: "/notes/note", body: { revision: 5, text: "New." } },
		]),
	);
});

it("keeps the person's words when the note changed elsewhere, and replaces the saved ones on a second save", async () => {
	held = { ...EMPTY, note };
	refuses(409);
	const user = await openPage();
	await user.click(await screen.findByRole("button", { name: "Edit your note" }));
	held = { ...EMPTY, note: { ...note, revision: 6, text: "From elsewhere." } };
	await writeIn(user, "Mine.");
	const dialog = within(screen.getByRole("dialog"));
	const alert = await dialog.findByRole("alert");
	await waitFor(() => expect(alert.textContent).toContain("From elsewhere."));
	expect(dialog.getByRole<HTMLTextAreaElement>("textbox").value).toBe("Mine.");

	takes({ ...EMPTY, note: { ...note, revision: 7, text: "Mine." } });
	await user.click(dialog.getByRole("button", { name: "Save" }));
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	expect(sent.map((one) => one.body)).toStrictEqual([{ revision: 6, text: "Mine." }]);
});

it("deletes the note at its revision after the person confirmed and signed in again", async () => {
	held = { ...EMPTY, note };
	refuses(403, { type: problemType("step-up-required"), maxAgeSeconds: 300 });
	const user = await openPage();
	await user.click(await screen.findByRole("button", { name: "Delete your note" }));
	await user.click(
		within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Delete" }),
	);
	const access = await screen.findByRole("dialog", { name: "Confirm access" });
	expect(screen.queryByText(note.text)).not.toBeNull();
	expect(screen.queryByText("We could not apply your change")).toBeNull();
	await user.keyboard("{Escape}");
	await waitFor(() => expect(access.isConnected).toBe(false));

	takes(EMPTY);
	await user.click(screen.getByRole("button", { name: "Delete your note" }));
	await user.click(
		within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Delete" }),
	);
	await screen.findByText("You have not written about yourself.");
	// The button that had the focus left with the note.
	await waitFor(() =>
		expect(document.activeElement).toBe(screen.getByRole("heading", { name: "About you" })),
	);
	expect(sent).toStrictEqual([
		{ method: "DELETE", path: "/notes/note?revision=5", body: undefined },
	]);
});
