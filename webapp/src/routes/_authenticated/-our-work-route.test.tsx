import { focusManager } from "@tanstack/react-query";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, expect, it } from "vitest";

import { getPersonalGoalQueryKey } from "@/api/@tanstack/react-query.gen";
import { problemType } from "@/lib/problem-detail";
import { server } from "@/mocks/server";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	testQueryClient,
} from "@/test/router-harness";

const GOAL = "*/user/personal-goal";
const FIELD = "What do you want to get better at?";
const WORDS = "Write review comments that say why a change matters.";

beforeAll(async () => loadRouteCode("/our-work"), ROUTE_RENDER_WAIT.timeout);
beforeEach(() => {
	// The page needs no workspace: the account has none.
	server.use(http.get("*/workspaces", () => HttpResponse.json([])));
});

it("saves a first goal at revision 0 for an account with no workspace", async () => {
	const writes: unknown[] = [];
	server.use(
		http.get(GOAL, () => HttpResponse.json({ revision: 0 })),
		http.put(GOAL, async ({ request }) => {
			writes.push(await request.json());
			return HttpResponse.json({ revision: 1, words: WORDS });
		}),
	);
	const user = userEvent.setup();
	renderRouteAt("/our-work");
	await user.type(await screen.findByRole("textbox", { name: FIELD }, ROUTE_RENDER_WAIT), WORDS);
	await user.click(screen.getByRole("button", { name: "Save goal" }));

	await waitFor(() => expect(writes).toStrictEqual([{ revision: 0, words: WORDS }]));
	await screen.findByRole("button", { name: "Forget goal" });
	expect(screen.getByRole<HTMLTextAreaElement>("textbox", { name: FIELD }).value).toBe(WORDS);
});

it("reloads the goal and says so when an edit names a stale revision", async () => {
	const elsewhere = "Ask one question before I suggest a change.";
	let current = { revision: 1, words: WORDS };
	const writes: unknown[] = [];
	server.use(
		http.get(GOAL, () => HttpResponse.json(current)),
		http.put(GOAL, async ({ request }) => {
			writes.push(await request.json());
			current = { revision: 2, words: elsewhere };
			return HttpResponse.json(
				{ status: 409, detail: "Your goal changed. Open it again before you save." },
				{ status: 409 },
			);
		}),
	);
	const user = userEvent.setup();
	renderRouteAt("/our-work");
	await user.type(await screen.findByDisplayValue(WORDS, undefined, ROUTE_RENDER_WAIT), " Today.");
	await user.click(screen.getByRole("button", { name: "Save changes" }));

	const alert = await screen.findByRole("alert");
	expect(alert.textContent).toContain("Your goal changed elsewhere");
	expect(writes).toStrictEqual([{ revision: 1, words: `${WORDS} Today.` }]);
	expect(screen.getByRole<HTMLTextAreaElement>("textbox", { name: FIELD }).value).toBe(elsewhere);
});

it("keeps the words being typed when the window gets focus again", async () => {
	let reads = 0;
	server.use(
		http.get(GOAL, () => {
			reads += 1;
			return HttpResponse.json({ revision: 1, words: WORDS });
		}),
	);
	const queryClient = testQueryClient();
	const user = userEvent.setup();
	renderRouteAt("/our-work", queryClient);
	await user.type(await screen.findByDisplayValue(WORDS, undefined, ROUTE_RENDER_WAIT), " Today.");

	try {
		// A focus refetch starts synchronously, so a fetch would show here at once.
		act(() => {
			focusManager.setFocused(false);
			focusManager.setFocused(true);
		});
		expect(queryClient.isFetching({ queryKey: getPersonalGoalQueryKey() })).toBe(0);
	} finally {
		focusManager.setFocused(undefined);
	}

	expect(reads).toBe(1);
	expect(screen.getByRole<HTMLTextAreaElement>("textbox", { name: FIELD }).value).toBe(
		`${WORDS} Today.`,
	);
});

it("forgets the goal at its revision, and a new goal saves after the forget", async () => {
	const forgets: (string | null)[] = [];
	const writes: unknown[] = [];
	server.use(
		http.get(GOAL, () => HttpResponse.json({ revision: 2, words: WORDS })),
		http.delete(GOAL, ({ request }) => {
			forgets.push(new URL(request.url).searchParams.get("revision"));
			return HttpResponse.json({ revision: 3, words: null });
		}),
		http.put(GOAL, async ({ request }) => {
			writes.push(await request.json());
			return HttpResponse.json({ revision: 4, words: "Explain one test I add." });
		}),
	);
	const user = userEvent.setup();
	renderRouteAt("/our-work");
	await user.click(await screen.findByRole("button", { name: "Forget goal" }, ROUTE_RENDER_WAIT));
	await user.click(
		within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Forget goal" }),
	);

	await screen.findByText("You forgot your goal");
	expect(forgets).toStrictEqual(["2"]);
	expect(screen.queryByDisplayValue(WORDS)).toBeNull();
	await user.type(screen.getByRole("textbox", { name: FIELD }), "Explain one test I add.");
	await user.click(screen.getByRole("button", { name: "Save goal" }));
	await waitFor(() =>
		expect(writes).toStrictEqual([{ revision: 3, words: "Explain one test I add." }]),
	);
});

it("asks for a recent sign-in when the server refuses to forget, and keeps the goal", async () => {
	server.use(
		http.get(GOAL, () => HttpResponse.json({ revision: 2, words: WORDS })),
		http.delete(GOAL, () =>
			HttpResponse.json(
				{ status: 403, type: problemType("step-up-required"), maxAgeSeconds: 300 },
				{ status: 403 },
			),
		),
	);
	const user = userEvent.setup();
	renderRouteAt("/our-work");
	await user.click(await screen.findByRole("button", { name: "Forget goal" }, ROUTE_RENDER_WAIT));
	await user.click(
		within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Forget goal" }),
	);

	await screen.findByRole("dialog", { name: "Confirm access" });
	expect(screen.queryByDisplayValue(WORDS)).not.toBeNull();
	expect(screen.queryByText("We could not forget your goal")).toBeNull();
});
