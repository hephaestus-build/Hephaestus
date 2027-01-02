import { QueryClientProvider } from "@tanstack/react-query";
import { render, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeEach, expect, it } from "vitest";

import type { Goal, LearningOutcome, LinkedLearningEntry } from "@/api/types.gen";
import { ToastHost } from "@/components/ui/ToastHost";
import { server } from "@/mocks/server";
import { testQueryClient } from "@/test/router-harness";

import { EVERYWHERE, GOAL, OF_DELETED_WORKSPACE, OUTCOME_GOAL } from "./goal-examples";
import { InFocusContainer } from "./InFocusContainer";

const GOALS = "*/workspaces/acme/plans/goals";
const GOAL_OF_THE_ACCOUNT = "*/user/plans/goals/*";

const ref = (
	key: string,
	name: string,
	type: LinkedLearningEntry["type"],
): LinkedLearningEntry => ({
	key,
	name,
	summary: "",
	minutes: null,
	source: null,
	type,
	kind: "OUTCOME",
	state: "ACTIVE",
});
const testing = ref("testing", "Testing", "COMPETENCY");
const failing = ref("failing-first", "I can write a test that fails first", "LEARNING_OUTCOME");
const inList = (one: LinkedLearningEntry, rest: Partial<LearningOutcome>): LearningOutcome => ({
	key: one.key,
	name: one.name,
	type: one.type,
	summary: "",
	icon: null,
	color: null,
	helpedBy: [],
	helpsWith: [],
	...rest,
});
const outcomes = [
	inList(testing, { icon: "TestTube", color: "green", helpedBy: [failing] }),
	inList(failing, { helpsWith: [testing] }),
];

let held: Goal[];
let sent: { to: string; body: unknown }[];

/** The server records each change and answers with `next`. */
function takes(...next: Goal[]) {
	const take: Parameters<typeof http.all>[1] = async ({ request }) => {
		const path = new URL(request.url).pathname;
		sent.push({ to: path.slice(path.indexOf("/goals")), body: await request.json() });
		held = next;
		return HttpResponse.json(next);
	};
	server.use(http.post(GOALS, take), http.put(GOAL_OF_THE_ACCOUNT, take));
}

async function open() {
	const user = userEvent.setup();
	render(
		<QueryClientProvider client={testQueryClient()}>
			<InFocusContainer
				workspaceSlug="acme"
				learning={{ status: "ready", outcomes }}
				entryLink={(key) => <a href={`#${key}`} />}
				goalsLink={<a href="#goals" />}
			/>
			<ToastHost />
		</QueryClientProvider>,
	);
	await screen.findByRole("heading", { name: "In focus" });
	await waitFor(() => expect(screen.queryByText("Loading what you have in focus")).toBeNull());
	return user;
}

async function choose(user: Awaited<ReturnType<typeof open>>, of: string, action: string) {
	await user.click(await screen.findByRole("button", { name: `Actions for ${of}` }));
	await user.click(await screen.findByRole("menuitem", { name: action }));
}

beforeEach(() => {
	held = [];
	sent = [];
	server.use(http.get(GOALS, () => HttpResponse.json(held)));
});

it("shows the active goals, and the place of a learning outcome", async () => {
	held = [
		{ ...OUTCOME_GOAL, outcome: { key: failing.key, name: failing.name, type: failing.type } },
		EVERYWHERE,
		{ ...GOAL, id: "reached", words: "Reached already.", state: "REACHED" },
	];
	await open();
	const rows = within(await screen.findByRole("list", { name: "In focus" }));
	rows.getByRole("link", { name: failing.name });
	rows.getByText("Learning outcome of Testing");
	rows.getByText(EVERYWHERE.words);
	expect(screen.queryByText("Reached already.")).toBeNull();
});

it("adds an outcome, and does not offer it again", async () => {
	takes(OUTCOME_GOAL);
	const user = await open();
	await user.click(await screen.findByRole("button", { name: "Add to focus" }));
	await user.click(await screen.findByRole("option", { name: "Testing" }));
	await screen.findByRole("list", { name: "In focus" });
	expect(sent).toStrictEqual([{ to: "/goals", body: { outcome: "testing" } }]);
	await user.click(screen.getByRole("button", { name: "Add to focus" }));
	const again = await screen.findByRole("option", { name: /^Testing/u });
	expect(again.getAttribute("aria-disabled")).toBe("true");
});

it("writes the words of an outcome at its revision, and keeps them when the goal changed elsewhere", async () => {
	held = [OUTCOME_GOAL];
	const user = await open();
	await user.click(await screen.findByRole("button", { name: "Add a goal for Testing" }));
	const dialog = within(await screen.findByRole("dialog"));
	await user.type(dialog.getByRole("textbox"), "Mine.");
	held = [{ ...OUTCOME_GOAL, revision: 8, words: "From elsewhere." }];
	server.use(
		http.all(GOAL_OF_THE_ACCOUNT, () => HttpResponse.json({ status: 409 }, { status: 409 }), {
			once: true,
		}),
	);
	await user.click(dialog.getByRole("button", { name: "Save" }));
	const alert = await dialog.findByRole("alert");
	await waitFor(() => expect(alert.textContent).toContain("From elsewhere."));
	expect(dialog.getByRole<HTMLTextAreaElement>("textbox").value).toBe("Mine.");

	takes({ ...OUTCOME_GOAL, revision: 9, words: "Mine." });
	await user.click(dialog.getByRole("button", { name: "Save" }));
	await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
	expect(sent).toStrictEqual([
		{ to: "/goals/outcome", body: { revision: 8, state: "ACTIVE", words: "Mine." } },
	]);
});

it("takes a reached goal out of focus, and Undo brings it back at the new revision", async () => {
	held = [GOAL];
	// The answer has every goal of the person, and this workspace does not use the other one.
	takes({ ...GOAL, revision: 4, state: "REACHED" }, OF_DELETED_WORKSPACE);
	const user = await open();
	await choose(user, GOAL.words, "Mark goal as reached");
	await screen.findByText("Nothing in focus");
	takes({ ...GOAL, revision: 5 });
	await user.click(await screen.findByRole("button", { name: "Undo" }));
	await screen.findByRole("list", { name: "In focus" });
	expect(sent).toStrictEqual([
		{ to: "/goals/goal", body: { revision: 3, state: "REACHED" } },
		{ to: "/goals/goal", body: { revision: 4, state: "ACTIVE" } },
	]);
});

it("keeps the goal in focus when the server refuses to remove it, and says so", async () => {
	held = [GOAL];
	server.use(
		http.all(GOAL_OF_THE_ACCOUNT, () => HttpResponse.json({ status: 500 }, { status: 500 })),
	);
	const user = await open();
	await choose(user, GOAL.words, "Remove from focus");
	await screen.findByText("We could not change what you have in focus");
	screen.getByText(GOAL.words);
});
