import { screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, expect, it } from "vitest";

import type { MentorProfile } from "@/api/types.gen";
import { problemType } from "@/lib/problem-detail";
import { server } from "@/mocks/server";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

const PROFILE = "*/user/mentor-profile";
const goal = {
	id: "goal",
	revision: 2,
	words: "Say why a change matters.",
	startedBy: "PERSON",
	state: "ACTIVE",
} as const;
const EMPTY: MentorProfile = { goals: [], preferences: [] };

let held: MentorProfile;
let sent: { method: string; path: string; body: unknown }[];

/** The server takes each change, records it, and answers with `next`. */
function takes(next: MentorProfile) {
	server.use(
		http.all(`${PROFILE}/*`, async ({ request }) => {
			const url = new URL(request.url);
			const text = await request.text();
			sent.push({
				method: request.method,
				path: url.pathname.split("/mentor-profile")[1] + url.search,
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
	renderRouteAt("/our-work");
	await screen.findByRole("heading", { name: "Learning goals" }, ROUTE_RENDER_WAIT);
	return user;
}

async function writeIn(user: ReturnType<typeof userEvent.setup>, words: string) {
	const dialog = within(await screen.findByRole("dialog"));
	await user.clear(dialog.getByRole("textbox"));
	await user.type(dialog.getByRole("textbox"), words);
	await user.click(dialog.getByRole("button", { name: "Save" }));
}

beforeAll(async () => loadRouteCode("/our-work"), ROUTE_RENDER_WAIT.timeout);
beforeEach(() => {
	held = EMPTY;
	sent = [];
	server.use(
		// The page needs no workspace: the account has none.
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get(PROFILE, () => HttpResponse.json(held)),
	);
});

it.each([
	["Add goal", { method: "POST", path: "/goals", body: { words: "Mine." } }],
	["Add preference", { method: "PUT", path: "/preferences", body: { words: "Mine." } }],
	["Add note", { method: "POST", path: "/notes", body: { text: "Mine." } }],
])("saves a first text with %s", async (button, request) => {
	takes({ ...EMPTY, goals: [{ ...goal, words: "Saved." }] });
	const user = await openPage();
	await user.click(await screen.findByRole("button", { name: button }));
	await writeIn(user, "Mine.");
	await screen.findByText("Saved.");
	expect(sent).toStrictEqual([request]);
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
});

it("changes each saved text at its revision", async () => {
	held = {
		goals: [goal],
		preferences: [{ id: "one", onKind: "practice", onId: "tests", words: "Only what is missing." }],
		note: { id: "note", revision: 5, text: "I know databases." },
	};
	takes(held);
	const user = await openPage();
	await user.click(await screen.findByRole("button", { name: `Edit ${goal.words}` }));
	await writeIn(user, "New.");
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	await user.click(screen.getByRole("button", { name: "Edit Only what is missing." }));
	await writeIn(user, "New.");
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	await user.click(screen.getByRole("button", { name: "Edit your note" }));
	await writeIn(user, "New.");
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	await user.click(screen.getByRole("combobox", { name: `State of ${goal.words}` }));
	await user.click(screen.getByRole("option", { name: "Reached" }));

	await waitFor(() =>
		expect(sent).toStrictEqual([
			{
				method: "PUT",
				path: "/goals/goal",
				body: { revision: 2, words: "New.", state: "ACTIVE" },
			},
			{
				method: "PUT",
				path: "/preferences",
				body: { onKind: "practice", onId: "tests", words: "New." },
			},
			{ method: "PUT", path: "/notes/note", body: { revision: 5, text: "New." } },
			{
				method: "PUT",
				path: "/goals/goal",
				body: { revision: 2, words: goal.words, state: "REACHED" },
			},
		]),
	);
});

it("keeps the person's words when the goal changed elsewhere, and replaces the saved ones on a second save", async () => {
	held = { ...EMPTY, goals: [goal] };
	refuses(409);
	const user = await openPage();
	await user.click(await screen.findByRole("button", { name: `Edit ${goal.words}` }));
	held = { ...EMPTY, goals: [{ ...goal, revision: 3, words: "From elsewhere." }] };
	await writeIn(user, "Mine.");
	const dialog = within(screen.getByRole("dialog"));
	const alert = await dialog.findByRole("alert");
	await waitFor(() => expect(alert.textContent).toContain("From elsewhere."));
	expect(dialog.getByRole<HTMLTextAreaElement>("textbox").value).toBe("Mine.");

	takes({ ...EMPTY, goals: [{ ...goal, revision: 4, words: "Mine." }] });
	await user.click(dialog.getByRole("button", { name: "Save" }));
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	expect(sent.map((one) => one.body)).toStrictEqual([
		{ revision: 3, words: "Mine.", state: "ACTIVE" },
	]);
});

it("deletes a goal at its revision after the person confirmed", async () => {
	held = { ...EMPTY, goals: [goal] };
	takes(EMPTY);
	const user = await openPage();
	await user.click(await screen.findByRole("button", { name: `Delete ${goal.words}` }));
	const confirm = within(await screen.findByRole("alertdialog"));
	confirm.getByText(goal.words);
	expect(sent).toStrictEqual([]);
	await user.click(confirm.getByRole("button", { name: "Delete" }));
	await screen.findByText("You have no learning goals.");
	expect(sent).toStrictEqual([
		{ method: "DELETE", path: "/goals/goal?revision=2", body: undefined },
	]);
});

it("asks for a recent sign-in when the server refuses a deletion, and keeps the goal", async () => {
	held = { ...EMPTY, goals: [goal] };
	refuses(403, { type: problemType("step-up-required"), maxAgeSeconds: 300 });
	const user = await openPage();
	await user.click(await screen.findByRole("button", { name: `Delete ${goal.words}` }));
	await user.click(
		within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Delete" }),
	);
	await screen.findByRole("dialog", { name: "Confirm access" });
	expect(screen.queryByText(goal.words)).not.toBeNull();
	expect(screen.queryByText("We could not apply your change")).toBeNull();
});
