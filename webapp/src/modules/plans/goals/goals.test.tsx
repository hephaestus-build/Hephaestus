import { type QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { act, renderHook, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, expect, it } from "vitest";

import { listGoalsQueryKey, listWorkspaceGoalsQueryKey } from "@/api/@tanstack/react-query.gen";
import type { Goal } from "@/api/types.gen";
import { problemType } from "@/lib/problem-detail";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { GOAL } from "@/modules/plans/goals/goal-examples";
import { useOutcomeFocus } from "@/modules/plans/goals/use-outcome-focus";
import { ConversationFake } from "@/test/conversation-server";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	testQueryClient,
} from "@/test/router-harness";

const GOALS = "*/user/plans/goals";

let queryClient: QueryClient;
let held: Goal[];
let sent: { method: string; path: string; body: unknown }[];

/** The server takes each change, records it, and answers with `next`. */
function takes(...next: Goal[]) {
	const take: Parameters<typeof http.all>[1] = async ({ request }) => {
		const url = new URL(request.url);
		const text = await request.text();
		sent.push({
			method: request.method,
			path: url.pathname.replace(/^.*\/(?=user\/|workspaces\/)/u, "") + url.search,
			body: text === "" ? undefined : JSON.parse(text),
		});
		held = next;
		return HttpResponse.json(next);
	};
	server.use(
		http.post(GOALS, take),
		http.all(`${GOALS}/*`, take),
		http.post("*/workspaces/acme/plans/goals", take),
	);
}

function refuses(status: number, body: object = {}) {
	server.use(http.all(`${GOALS}/*`, () => HttpResponse.json({ status, ...body }, { status })));
}

async function openPage() {
	const user = userEvent.setup();
	queryClient = renderRouteAt("/goals");
	await screen.findByRole("button", { name: "Add goal" }, ROUTE_RENDER_WAIT);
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
	held = [];
	sent = [];
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get("*/user/profile", () => HttpResponse.json({ preferences: [] })),
		http.get(GOALS, () => HttpResponse.json(held)),
	);
});

it("writes a goal without a workspace on the page of the account, and says that none uses it yet", async () => {
	takes({ ...GOAL, words: "Saved." });
	const user = await openPage();
	await user.click(screen.getByRole("button", { name: "Add goal" }));
	const dialog = await screen.findByRole("dialog");
	expect(dialog.textContent).toContain("No workspace uses it");
	await writeIn(user, "Mine.");
	await screen.findByText("Saved.");
	expect(sent).toStrictEqual([
		{ method: "POST", path: "user/plans/goals", body: { words: "Mine." } },
	]);
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
});

it("writes a goal in the workspace of the page, and keeps the goals of other workspaces in the list", async () => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		...new ConversationFake("acme").handlers(),
	);
	const other: Goal = { ...GOAL, id: "other", words: "Of another workspace." };
	takes(other, { ...GOAL, words: "Saved." });
	const user = await openPage();
	await user.click(screen.getByRole("button", { name: "Add goal" }));
	const dialog = await screen.findByRole("dialog");
	expect(dialog.textContent).toContain("uses it in acme");
	await writeIn(user, "Mine.");
	await screen.findByText("Saved.");
	expect(screen.queryByText("Of another workspace.")).not.toBeNull();
	expect(sent).toStrictEqual([
		{ method: "POST", path: "workspaces/acme/plans/goals", body: { words: "Mine." } },
	]);
});

it("changes the words, the state and the workspaces of a goal at its revision", async () => {
	held = [GOAL];
	takes(GOAL);
	const user = await openPage();
	const workspaceList = listWorkspaceGoalsQueryKey({ path: { workspaceSlug: "acme" } });
	const isOld = () => queryClient.getQueryState(workspaceList)?.isInvalidated;
	queryClient.setQueryData(workspaceList, [GOAL]);
	await user.click(await screen.findByRole("button", { name: `Edit ${GOAL.words}` }));
	await writeIn(user, "New.");
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	expect(isOld()).toBe(true);
	queryClient.setQueryData(workspaceList, [GOAL]);
	await user.click(screen.getByRole("combobox", { name: `State of ${GOAL.words}` }));
	await user.click(await screen.findByRole("option", { name: "Reached" }));
	await waitFor(() => expect(sent).toHaveLength(2));
	await waitFor(() => expect(isOld()).toBe(true));
	await user.click(
		await screen.findByRole("combobox", { name: `Workspaces that use ${GOAL.words}` }),
	);
	await user.click(await screen.findByRole("option", { name: "All workspaces" }));
	await waitFor(() => expect(sent).toHaveLength(3));
	await waitFor(() => expect(screen.queryAllByText("Goal saved")).not.toHaveLength(0));
	expect(document.activeElement).toBe(
		screen.getByRole("combobox", { name: `Workspaces that use ${GOAL.words}` }),
	);
	expect(sent.map(({ body }) => body)).toStrictEqual([
		{ revision: GOAL.revision, state: "ACTIVE", words: "New." },
		{ revision: GOAL.revision, state: "REACHED" },
		{ revision: GOAL.revision, state: "ACTIVE", everywhere: true },
	]);
});

it("keeps the person's words when the goal changed elsewhere, and replaces the saved ones on a second save", async () => {
	held = [GOAL];
	refuses(409);
	const user = await openPage();
	await user.click(await screen.findByRole("button", { name: `Edit ${GOAL.words}` }));
	held = [{ ...GOAL, revision: 8, words: "From elsewhere." }];
	await writeIn(user, "Mine.");
	const dialog = within(screen.getByRole("dialog"));
	const alert = await dialog.findByRole("alert");
	await waitFor(() => expect(alert.textContent).toContain("From elsewhere."));
	expect(dialog.getByRole<HTMLTextAreaElement>("textbox").value).toBe("Mine.");

	takes({ ...GOAL, revision: 9, words: "Mine." });
	await user.click(dialog.getByRole("button", { name: "Save" }));
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	expect(sent.map((one) => one.body)).toStrictEqual([
		{ revision: 8, state: "ACTIVE", words: "Mine." },
	]);
});

it("deletes a goal at its revision after the person confirmed", async () => {
	held = [GOAL];
	takes();
	const user = await openPage();
	await user.click(await screen.findByRole("button", { name: `Delete ${GOAL.words}` }));
	const confirm = within(await screen.findByRole("alertdialog"));
	confirm.getByText(GOAL.words);
	expect(sent).toStrictEqual([]);
	await user.click(confirm.getByRole("button", { name: "Delete" }));
	await screen.findByText("You have no goals.");
	await screen.findByText("Goal deleted");
	await waitFor(() =>
		expect(document.activeElement).toBe(screen.getByRole("button", { name: "Add goal" })),
	);
	expect(sent).toStrictEqual([
		{ method: "DELETE", path: `user/plans/goals/goal?revision=${GOAL.revision}`, body: undefined },
	]);
});

it("asks for a recent sign-in when the server refuses a deletion, and keeps the goal", async () => {
	held = [GOAL];
	refuses(403, { type: problemType("step-up-required"), maxAgeSeconds: 300 });
	const user = await openPage();
	await user.click(await screen.findByRole("button", { name: `Delete ${GOAL.words}` }));
	await user.click(
		within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Delete" }),
	);
	await screen.findByRole("dialog", { name: "Confirm access" });
	expect(screen.queryByText(GOAL.words)).not.toBeNull();
	expect(screen.queryByText("We could not apply your change")).toBeNull();
});

it("lets the page of the account read its goals again after an outcome goes in focus", async () => {
	server.use(http.get("*/workspaces/acme/plans/goals", () => HttpResponse.json([])));
	takes(GOAL);
	const client = testQueryClient();
	client.setQueryData(listGoalsQueryKey(), []);
	const { result } = renderHook(() => useOutcomeFocus("acme"), {
		wrapper: ({ children }) => (
			<QueryClientProvider client={client}>{children}</QueryClientProvider>
		),
	});
	await waitFor(() => expect(result.current.isKnown).toBe(true));
	act(() => result.current.onToggle("testing"));
	await waitFor(() => expect(client.getQueryState(listGoalsQueryKey())?.isInvalidated).toBe(true));
});
