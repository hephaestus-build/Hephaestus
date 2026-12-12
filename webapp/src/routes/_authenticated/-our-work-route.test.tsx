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

	const alert = await within(screen.getByRole("main")).findByRole("alert");
	expect(alert.textContent).toContain("Your goal changed elsewhere");
	expect(writes).toStrictEqual([{ revision: 1, words: `${WORDS} Today.` }]);
	expect(screen.getByRole<HTMLTextAreaElement>("textbox", { name: FIELD }).value).toBe(elsewhere);
});

it("says so when the goal changed elsewhere while the person types, and shows the saved goal", async () => {
	const elsewhere = "Ask one question before I suggest a change.";
	let current = { revision: 1, words: WORDS };
	server.use(http.get(GOAL, () => HttpResponse.json(current)));
	const queryClient = testQueryClient();
	const user = userEvent.setup();
	renderRouteAt("/our-work", queryClient);
	await user.type(await screen.findByDisplayValue(WORDS, undefined, ROUTE_RENDER_WAIT), " Today.");

	// A window focus or a recovered session refetches the goal; another tab saved it meanwhile.
	current = { revision: 2, words: elsewhere };
	await act(async () => queryClient.invalidateQueries({ queryKey: getPersonalGoalQueryKey() }));

	const alert = await within(screen.getByRole("main")).findByRole("alert");
	expect(alert.textContent).toContain("Your goal changed elsewhere");
	expect(screen.getByRole<HTMLTextAreaElement>("textbox", { name: FIELD }).value).toBe(elsewhere);
});

it("shows a goal that changed elsewhere without a notice when nothing was being typed", async () => {
	const elsewhere = "Ask one question before I suggest a change.";
	let current = { revision: 1, words: WORDS };
	server.use(http.get(GOAL, () => HttpResponse.json(current)));
	const queryClient = testQueryClient();
	renderRouteAt("/our-work", queryClient);
	await screen.findByDisplayValue(WORDS, undefined, ROUTE_RENDER_WAIT);

	current = { revision: 2, words: elsewhere };
	await act(async () => queryClient.invalidateQueries({ queryKey: getPersonalGoalQueryKey() }));

	await screen.findByDisplayValue(elsewhere);
	expect(within(screen.getByRole("main")).queryByRole("alert")).toBeNull();
});

it("says that the person forgot the goal when they edited the field before Forget", async () => {
	server.use(
		http.get(GOAL, () => HttpResponse.json({ revision: 2, words: WORDS })),
		http.delete(GOAL, () => HttpResponse.json({ revision: 3, words: null })),
	);
	const user = userEvent.setup();
	renderRouteAt("/our-work");
	await user.type(await screen.findByDisplayValue(WORDS, undefined, ROUTE_RENDER_WAIT), " Sooner.");
	const regions = screen.getAllByRole("status");
	await user.click(screen.getByRole("button", { name: "Forget goal" }));
	await user.click(
		within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Forget goal" }),
	);

	const forgotten = await screen.findByText("You forgot your goal");
	expect(regions).toContain(forgotten.closest('[role="status"]'));
	expect(screen.queryByText("Your goal changed elsewhere")).toBeNull();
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

it("says so when the goal changed elsewhere after a Forget failed and the person typed again", async () => {
	let current: { revision: number; words?: string } = { revision: 2, words: WORDS };
	server.use(
		http.get(GOAL, () => HttpResponse.json(current)),
		http.delete(GOAL, () => HttpResponse.json({ status: 500 }, { status: 500 })),
	);
	const queryClient = testQueryClient();
	const user = userEvent.setup();
	renderRouteAt("/our-work", queryClient);
	await user.click(await screen.findByRole("button", { name: "Forget goal" }, ROUTE_RENDER_WAIT));
	await user.click(
		within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Forget goal" }),
	);
	await screen.findByText("We could not forget your goal");
	await user.type(screen.getByRole("textbox", { name: FIELD }), " Today.");

	// Another tab forgets the goal; a refetch brings the forgotten goal while the edit is in the field.
	current = { revision: 3 };
	await act(async () => queryClient.invalidateQueries({ queryKey: getPersonalGoalQueryKey() }));

	await screen.findByText("Your goal changed elsewhere");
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

it("opens the choices from Our work after the person declined them, and saves them there in one request", async () => {
	const writes: unknown[] = [];
	const firstAgreementReads: string[] = [];
	let held: unknown[] = [];
	const reflection = {
		id: "c1000000-0000-4000-8000-000000000001",
		state: "ACTIVE",
		aboutGoal: false,
		weekday: "FRIDAY",
		localTime: "16:00",
		timeZone: "UTC",
		revision: 1,
	};
	server.use(
		http.get(GOAL, () => HttpResponse.json({ revision: 0 })),
		http.get("*/user/check-ins", () => HttpResponse.json(held)),
		http.get("*/user/first-agreement", () => {
			firstAgreementReads.push("read");
			return HttpResponse.json({ answeredAt: "2026-12-01T10:00:00Z" });
		}),
		http.put("*/user/first-agreement", async ({ request }) => {
			writes.push(await request.json());
			held = [reflection];
			return HttpResponse.json({
				answeredAt: "2026-12-03T10:00:00Z",
				weeklyReflection: reflection,
			});
		}),
	);
	const user = userEvent.setup();
	renderRouteAt("/our-work");
	const show = await screen.findByRole("button", { name: "Show choices" }, ROUTE_RENDER_WAIT);
	// The card waits for the person to open it.
	expect(screen.queryByRole("region", { name: "What Hephaestus can do next" })).toBeNull();
	expect(firstAgreementReads).toStrictEqual([]);

	await user.click(show);
	const card = await screen.findByRole("region", { name: "What Hephaestus can do next" });
	await user.click(await within(card).findByRole("checkbox", { name: "Weekly reflection" }));
	await user.click(within(card).getByRole("button", { name: "Save" }));

	await screen.findByRole("button", { name: "Show choices" });
	expect(writes).toHaveLength(1);
	expect(writes[0]).toMatchObject({ weeklyReflection: { weekday: "FRIDAY", localTime: "16:00" } });
	expect(screen.queryByRole("region", { name: "What Hephaestus can do next" })).toBeNull();
	await screen.findByText(/Change or stop it in Check-ins\./u);
});

it("says on Our work that Not now keeps the choices out of the conversation, without sending the person to Our work", async () => {
	server.use(
		http.get(GOAL, () => HttpResponse.json({ revision: 0 })),
		http.get("*/user/check-ins", () => HttpResponse.json([])),
		http.get("*/user/first-agreement", () => HttpResponse.json({})),
		http.put("*/user/first-agreement", () =>
			HttpResponse.json({ answeredAt: "2026-12-03T10:00:00Z" }),
		),
	);
	const user = userEvent.setup();
	renderRouteAt("/our-work");
	await user.click(await screen.findByRole("button", { name: "Show choices" }, ROUTE_RENDER_WAIT));
	const card = await screen.findByRole("region", { name: "What Hephaestus can do next" });
	await user.click(await within(card).findByRole("button", { name: "Not now" }));

	await screen.findByText("Hephaestus will not offer these choices in your conversation again.");
	expect(screen.queryByText(/on Our work/u)).toBeNull();
});
