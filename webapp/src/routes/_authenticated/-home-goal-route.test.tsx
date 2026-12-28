import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, expect, it, vi } from "vitest";

import {
	getOwnPracticeProfileOverviewQueryKey,
	getPersonalGoalQueryKey,
	listMyHomePlansQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { OWN_PLAN } from "@/areas/mentor/plans/fixtures";
import { problemType } from "@/lib/problem-detail";
import { workspaceOnboarding } from "@/mocks/fixtures/onboarding";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { OVERVIEW_FIXTURE } from "@/stories/practice-profile-story-mock-data";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	testQueryClient,
} from "@/test/router-harness";

const GOAL = "*/user/personal-goal";
const FIELD = "What do you want to get better at?";
const WORDS = "Write review comments that say why a change matters.";

beforeAll(
	async () => loadRouteCode("/home", "/home/plans", "/home/feedback"),
	ROUTE_RENDER_WAIT.timeout,
);
beforeEach(() => {
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("garden", { displayName: "Garden planner" })]),
		),
		http.get("*/workspaces/:slug/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/workspaces/:slug/practice-profile/overview", () =>
			HttpResponse.json(OVERVIEW_FIXTURE),
		),
		http.get("*/user/home/feedback", () =>
			HttpResponse.json({ scopes: [], page: { content: [] }, unavailable: [] }),
		),
		http.get("*/user/home/plans", () => HttpResponse.json({ plans: [], unavailable: [] })),
		http.get("*/user/home/activity", () => HttpResponse.json({ hasNew: false })),
	);
});

it("shows the private goal alongside one empty workspace state", async () => {
	const getGoal = vi.fn(() => HttpResponse.json({ revision: 1, words: WORDS }));
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get(GOAL, getGoal),
	);
	renderRouteAt("/home");
	await screen.findByRole("heading", { name: "No workspace" }, ROUTE_RENDER_WAIT);
	await screen.findByText(WORDS, undefined, ROUTE_RENDER_WAIT);
	expect(screen.getAllByRole("heading", { name: "No workspace" })).toHaveLength(1);
	expect(getGoal).toHaveBeenCalledOnce();
});

it.each([
	["plans", "A workspace admin can publish a plan for you or your workspace."],
	["feedback", "No feedback matches this view"],
])("retries unavailable %s by workspace before showing an empty list", async (list, empty) => {
	const path = `*/user/home/${list}`;
	const unavailable = [{ slug: "garden", name: "Garden planner" }];
	server.use(
		http.get(
			path,
			() => HttpResponse.json({ scopes: [], page: { content: [] }, plans: [], unavailable }),
			{ once: true },
		),
	);
	renderRouteAt(`/home/${list}`);
	const retry = await screen.findByRole(
		"button",
		{ name: `Retry loading ${list} for Garden planner` },
		ROUTE_RENDER_WAIT,
	);
	expect(screen.queryByText(empty)).toBeNull();
	expect(screen.queryByText("All 0")).toBeNull();
	await userEvent.click(retry);
	await screen.findByText(empty, undefined, ROUTE_RENDER_WAIT);
});

it("marks each displayed plan version once, even when the first write fails", async () => {
	let version = 1;
	let name = "Garden planner";
	const writes: string[] = [];
	server.use(
		http.get("*/user/home/plans", () =>
			HttpResponse.json({
				plans: [
					{
						workspace: { slug: "garden", name },
						plan: { ...OWN_PLAN, homeNew: true, publishedVersion: version },
						state: "RUNNING",
					},
				],
				unavailable: [],
			}),
		),
		http.post(`*/workspaces/garden/mentoring-plans/${OWN_PLAN.id}/versions/1/seen`, () => {
			writes.push("1");
			return new HttpResponse(null, { status: 503 });
		}),
		http.post(`*/workspaces/garden/mentoring-plans/${OWN_PLAN.id}/versions/2/seen`, () => {
			writes.push("2");
			return new HttpResponse(null, { status: 204 });
		}),
	);
	const client = renderRouteAt("/home/plans");
	await waitFor(() => expect(writes).toStrictEqual(["1"]), ROUTE_RENDER_WAIT);
	const refresh = async () => client.invalidateQueries({ queryKey: listMyHomePlansQueryKey() });
	name = "New garden";
	await act(refresh);
	await screen.findByText(name);
	version = 2;
	await act(refresh);
	await waitFor(() => expect(writes).toStrictEqual(["1", "2"]));
	await waitFor(() => expect(screen.queryByText("New")).toBeNull());
});

it("does not describe unreadable review history as a first day", async () => {
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("garden", { practicesEnabled: true })]),
		),
		http.get("*/workspaces/garden/practice-profile/overview", () =>
			HttpResponse.json({ status: 403 }, { status: 403 }),
		),
		http.get(GOAL, () => HttpResponse.json({ revision: 1, words: WORDS })),
	);
	const queryClient = renderRouteAt("/home");
	const key = getOwnPracticeProfileOverviewQueryKey({ path: { workspaceSlug: "garden" } });
	await waitFor(
		() => expect(queryClient.getQueryState(key)?.status).toBe("error"),
		ROUTE_RENDER_WAIT,
	);
	expect(screen.queryByText(/^No feedback yet/u)).toBeNull();
	expect(screen.queryByText("No new or open feedback")).toBeNull();
});

it("shows a newer workspace's first steps alongside feedback from another workspace", async () => {
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([
				workspaceListItem("garden", { displayName: "Garden planner" }),
				workspaceListItem("harbour", { id: 2, displayName: "Harbour Course" }),
			]),
		),
		http.get("*/workspaces/garden/practices/results", () =>
			HttpResponse.json({ content: [], page: 0, size: 100, totalElements: 0, totalPages: 0 }),
		),
		http.get("*/workspaces/harbour/onboarding/me", () =>
			HttpResponse.json({
				...workspaceOnboarding("Harbour Course"),
				enabled: true,
				aiOptions: [
					{ choice: "CLOUD", conversationReady: true, practiceReviewsReady: true, models: [] },
				],
			}),
		),
		http.get("*/user/home/feedback", () =>
			HttpResponse.json({
				scopes: [],
				page: {
					content: [
						{
							workspace: { slug: "garden", name: "Garden planner" },
							feedback: {
								id: "00000000-0000-4000-8000-000000000240",
								headline: "Explain the changed behavior",
								practice: "Describe changes",
								practiceSlug: "describe-changes",
								preparedAt: "2026-10-19T13:00:00Z",
								open: true,
								isNew: false,
							},
						},
					],
				},
				unavailable: [],
			}),
		),
		http.post("*/workspaces/garden/practices/feedback/practice-page/:feedbackId/read", () =>
			HttpResponse.json({ status: 503 }, { status: 503 }),
		),
		http.get(GOAL, () => HttpResponse.json({ revision: 1, words: WORDS })),
	);
	renderRouteAt("/home");
	const setup = await screen.findByRole(
		"region",
		{ name: "First steps · Harbour Course" },
		ROUTE_RENDER_WAIT,
	);
	expect(
		within(setup)
			.getByRole("link", { name: /^Next ·/u })
			.getAttribute("href"),
	).toContain("/w/harbour/onboarding");
	const feedback = await screen.findByRole(
		"button",
		{ name: /Explain the changed behavior.*Garden planner/u },
		ROUTE_RENDER_WAIT,
	);
	expect(feedback.textContent).toContain("Garden planner");
});

it("reads the recent results in the card's workspace and links its practice history", async () => {
	const preparedAt = "2026-10-19T13:00:00Z";
	const id = "00000000-0000-4000-8000-000000000241";
	const reviewId = "00000000-0000-4000-8000-000000000242";
	const resultId = "00000000-0000-4000-8000-000000000243";
	const practiceSlug = "describe-changes";
	const headline = "Explain the changed behavior";
	const reads: URLSearchParams[] = [];
	server.use(
		http.get("*/workspaces/garden/practice-groups/standings", () => HttpResponse.json([])),
		http.get("*/user/home/feedback", () =>
			HttpResponse.json({
				scopes: [],
				page: {
					content: [
						{
							workspace: { slug: "garden", name: "Garden planner" },
							feedback: {
								id,
								headline,
								practice: "Describe changes",
								practiceSlug,
								preparedAt,
								open: true,
								isNew: false,
							},
						},
					],
				},
				unavailable: [],
			}),
		),
		http.post("*/workspaces/garden/practices/feedback/practice-page/:feedbackId/read", () =>
			HttpResponse.json({
				id,
				headline,
				practiceName: "Describe changes",
				practiceSlug,
				preparedAt,
				readAt: preparedAt,
				kind: "FEEDBACK",
				body: "The reason for the change is missing.",
				nextStep: "Write the reason.",
				evidence: [],
				cleanWork: [],
				cleanNeeded: 3,
				closedAt: null,
				closedBy: null,
				response: null,
				withdrawn: false,
				unverifiedHistory: false,
				copy: null,
			}),
		),
		http.get("*/workspaces/garden/practices/results", ({ request }) => {
			reads.push(new URL(request.url).searchParams);
			return HttpResponse.json({
				content: [
					{
						id: resultId,
						reviewId,
						practiceName: "Describe changes",
						practiceSlug,
						recordedAt: preparedAt,
						item: { id: "42", kind: "scm.pull_request", provider: "GITHUB", label: "#42" },
						outcome: "DOES_NOT_APPLY",
						summary: "This change only renames a directory.",
						origin: "EVENT",
						currentness: "CURRENT",
						problems: [],
					},
				],
				page: 0,
				size: 100,
				totalElements: 1,
				totalPages: 1,
			});
		}),
		http.get(GOAL, () => HttpResponse.json({ revision: 1, words: WORDS })),
	);
	renderRouteAt("/home");
	await screen.findByRole("button", { name: /pull request #42/iu }, ROUTE_RENDER_WAIT);
	expect(reads.map((query) => Object.fromEntries(query))).toStrictEqual([
		{
			practiceSlug,
			size: "100",
			page: "0",
			sort: "NEWEST",
		},
	]);
	const history = new URL(
		screen.getByRole<HTMLAnchorElement>("link", { name: "Practice history" }).href,
	);
	expect(history.pathname).toBe("/w/garden/practices");
	expect(history.searchParams.get("practiceTab")).toBe("results");
	expect(history.searchParams.get("detail")).toContain(practiceSlug);
});

async function openGoalEditor(user: ReturnType<typeof userEvent.setup>, name = "Edit") {
	await user.click(await screen.findByRole("button", { name }, ROUTE_RENDER_WAIT));
}

it("saves a first goal at revision 0 and returns to the summary", async () => {
	const writes: unknown[] = [];
	server.use(
		http.get(GOAL, () => HttpResponse.json({ revision: 0 })),
		http.put(GOAL, async ({ request }) => {
			writes.push(await request.json());
			return HttpResponse.json({ revision: 1, words: WORDS });
		}),
	);
	const user = userEvent.setup();
	renderRouteAt("/home");
	await openGoalEditor(user, "Set a goal");
	await user.type(await screen.findByRole("textbox", { name: FIELD }, ROUTE_RENDER_WAIT), WORDS);
	await user.click(screen.getByRole("combobox", { name: "Use it in private answers in" }));
	await user.click(screen.getByRole("option", { name: "No workspace" }));
	await user.click(screen.getByRole("button", { name: "Save goal" }));

	await waitFor(() => expect(writes).toStrictEqual([{ revision: 0, words: WORDS }]));
	await screen.findByText(WORDS);
	expect(screen.queryByRole("textbox", { name: FIELD })).toBeNull();
	expect(screen.queryByRole("heading", { name: /check-ins/iu })).toBeNull();
});

it("offers an old goal the active workspaces, and says where answers use it after the save", async () => {
	const writes: unknown[] = [];
	let current: object = { revision: 1, words: WORDS, usedIn: null };
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([
				workspaceListItem("garden", { displayName: "Garden planner" }),
				workspaceListItem("library", { id: 2, displayName: "Library" }),
				workspaceListItem("closed", { id: 3, displayName: "Closed", status: "SUSPENDED" }),
			]),
		),
		http.get("*/workspaces/library/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get(GOAL, () => HttpResponse.json(current)),
		http.put(GOAL, async ({ request }) => {
			writes.push(await request.json());
			current = {
				revision: 2,
				words: WORDS,
				usedIn: { workspaceSlug: "library", workspaceName: "Library" },
			};
			return HttpResponse.json(current);
		}),
	);
	const user = userEvent.setup();
	renderRouteAt("/home?chromeWorkspace=library");
	await openGoalEditor(user);
	await screen.findByText(/No answer uses your goal now/u, undefined, ROUTE_RENDER_WAIT);

	await user.click(screen.getByRole("combobox", { name: "Use it in private answers in" }));
	await screen.findByRole("option", { name: "Library" });
	expect(screen.getAllByRole("option").map((option) => option.textContent)).toStrictEqual([
		"Garden planner",
		"Library",
		"No workspace",
	]);
	await user.click(screen.getByRole("option", { name: "Library" }));
	await user.click(screen.getByRole("button", { name: "Save changes" }));

	await screen.findByText(WORDS);
	expect(screen.queryByRole("link", { name: "Open the conversation in Library" })).toBeNull();
	await openGoalEditor(user);
	const link = await screen.findByRole("link", { name: "Open the conversation in Library" });
	expect(link.getAttribute("href")).toContain("/w/library/conversation");
	expect(writes).toStrictEqual([{ revision: 1, words: WORDS, workspaceSlug: "library" }]);
});

it("offers Forget but no save while the workspaces are unknown, and a save after a retry", async () => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json({ status: 500 }, { status: 500 })),
		http.get(GOAL, () => HttpResponse.json({ revision: 1, words: WORDS, usedIn: null })),
	);
	const user = userEvent.setup();
	renderRouteAt("/home");
	await openGoalEditor(user);
	await screen.findByText(
		"We could not load your workspaces, so you cannot save now",
		undefined,
		ROUTE_RENDER_WAIT,
	);
	await user.type(screen.getByRole("textbox", { name: FIELD }), " Today.");
	expect(screen.getByRole<HTMLButtonElement>("button", { name: "Save changes" }).disabled).toBe(
		true,
	);
	expect(screen.getByRole<HTMLButtonElement>("button", { name: "Forget goal" }).disabled).toBe(
		false,
	);

	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("garden", { displayName: "Garden planner" })]),
		),
		http.get("*/workspaces/garden/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
	);
	const progress = screen.getByRole("region", { name: "Your progress" });
	await user.click(within(progress).getByRole("button", { name: /Retry/u }));
	await screen.findByRole("combobox", { name: "Use it in private answers in" });
	expect(screen.getByRole<HTMLButtonElement>("button", { name: "Save changes" }).disabled).toBe(
		false,
	);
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
	renderRouteAt("/home");
	await openGoalEditor(user);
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
	renderRouteAt("/home", queryClient);
	await openGoalEditor(user);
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
	renderRouteAt("/home", queryClient);
	await screen.findByText(WORDS, undefined, ROUTE_RENDER_WAIT);

	current = { revision: 2, words: elsewhere };
	await act(async () => queryClient.invalidateQueries({ queryKey: getPersonalGoalQueryKey() }));

	await screen.findByText(elsewhere);
	expect(within(screen.getByRole("main")).queryByRole("alert")).toBeNull();
});

it("says that the person forgot the goal when they edited the field before Forget", async () => {
	server.use(
		http.get(GOAL, () => HttpResponse.json({ revision: 2, words: WORDS })),
		http.delete(GOAL, () => HttpResponse.json({ revision: 3, words: null })),
	);
	const user = userEvent.setup();
	renderRouteAt("/home");
	await openGoalEditor(user);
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
	renderRouteAt("/home");
	await openGoalEditor(user);
	await user.click(await screen.findByRole("button", { name: "Forget goal" }, ROUTE_RENDER_WAIT));
	await user.click(
		within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Forget goal" }),
	);

	await screen.findByText("You forgot your goal");
	expect(forgets).toStrictEqual(["2"]);
	expect(screen.queryByDisplayValue(WORDS)).toBeNull();
	await user.type(screen.getByRole("textbox", { name: FIELD }), "Explain one test I add.");
	await user.click(screen.getByRole("combobox", { name: "Use it in private answers in" }));
	await user.click(screen.getByRole("option", { name: "No workspace" }));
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
	renderRouteAt("/home", queryClient);
	await openGoalEditor(user);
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
	renderRouteAt("/home");
	await openGoalEditor(user);
	await user.click(await screen.findByRole("button", { name: "Forget goal" }, ROUTE_RENDER_WAIT));
	await user.click(
		within(await screen.findByRole("alertdialog")).getByRole("button", { name: "Forget goal" }),
	);

	await screen.findByRole("dialog", { name: "Confirm access" });
	expect(screen.queryByDisplayValue(WORDS)).not.toBeNull();
	expect(screen.queryByText("We could not forget your goal")).toBeNull();
});
