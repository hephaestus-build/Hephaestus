import { act, cleanup, fireEvent, screen, waitFor } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { assert, beforeAll, beforeEach, describe, expect, it, onTestFinished, vi } from "vitest";

import { currentUser } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { unauthenticatedUser } from "@/mocks/handlers";
import { server } from "@/mocks/server";

import {
	listMyTeamProjectsQueryKey,
	listWorkspacesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import * as joinToken from "@/routes/-team-project-join-token";
import { readJoinToken, storeJoinToken } from "@/routes/-team-project-join-token";
import { workspaceListGateOptions } from "@/runtime/auth/guard";
import { QUERY_STALE_TIME_MS } from "@/runtime/tanstack-query/query-defaults";
import { deferred, nextFrame } from "@/test/async";
import {
	ROUTE_RENDER_WAIT,
	loadRouteCode,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";

const TOKEN = "Zm9vYmFyYmF6cXV4cXV1eGNvcmdlZ3JhdWx0Z2FycGx";
const OTHER = "b3RoZXJvdGhlcm90aGVyb3RoZXJvdGhlcm90aGVyb3R";
const LINK = `/join/acme#${TOKEN}`;
const PAGE = "/join/acme/confirm";
/** Long after any token that these tests store: the token lives 30 minutes. */
const AFTER_LIFETIME = new Date("2100-01-01T00:00:00Z");
/** Not the id of the fixture account. */
const ANOTHER_ACCOUNT_ID = 4711;
const OLD_ARRIVAL = "0b5e7f3c-6a3d-4c1e-9f42-7d2a8e6b1c90";

const team = {
	teamId: "6f1c2a40-7d1e-4b6a-9a51-3c2d1e0f9a8b",
	name: "Team Lighthouse",
	workspace: { name: "Acme Lab", slug: "acme" },
	disclosures: [
		"JOINING_MAKES_YOU_A_WORKSPACE_MEMBER",
		"TEAM_HISTORY_IS_SHARED",
		"PERSONAL_CONVERSATIONS_STAY_PRIVATE",
	],
};

const joined = () => HttpResponse.json({ ...team, joinedAt: "2026-12-03T10:00:00Z" });

const notFound = () => HttpResponse.json({ title: "Not Found", status: 404 }, { status: 404 });

/** Serves the two join routes and records each body that reaches them. */
function serveJoin({
	preview = () => HttpResponse.json(team),
	join = () => HttpResponse.json({ ...team, joinedAt: "2026-12-03T10:00:00Z" }),
}: { preview?: () => Response; join?: () => Response | Promise<Response> } = {}) {
	const calls = { preview: [] as unknown[], join: [] as unknown[] };
	server.use(
		http.post("*/team-project-joins/acme/preview", async ({ request }) => {
			calls.preview.push(await request.json());
			return preview();
		}),
		http.post("*/team-project-joins/acme", async ({ request }) => {
			calls.join.push(await request.json());
			return join();
		}),
	);
	return calls;
}

/** Every URL that the page requests, so a test can show that the token is in none of them. */
function recordRequestUrls(): string[] {
	const urls: string[] = [];
	const record = ({ request }: { request: Request }) => {
		urls.push(request.url);
	};
	server.events.on("request:start", record);
	onTestFinished(() => {
		server.events.removeListener("request:start", record);
	});
	return urls;
}

const REFUSED = "This link does not work";
const REOPEN = "Open the link again";

/**
 * A tab that holds no usable token says to open the link again. It claims nothing about the link, so it never says
 * that the link does not work, and it offers no way to join.
 */
async function findReopen() {
	await screen.findByText(REOPEN, {}, ROUTE_RENDER_WAIT);
	expect(screen.queryByText(REFUSED)).toBeNull();
	expect(screen.queryByRole("button", { name: "Join team project" })).toBeNull();
}

const stored = (storage: Storage) => JSON.stringify(Object.entries(storage));

const JOIN_URL = "*/team-project-joins/acme";

beforeAll(async () => loadRouteCode(PAGE, "/login"), ROUTE_RENDER_WAIT.timeout);

beforeEach(() => {
	sessionStorage.clear();
	localStorage.clear();
	// Someone who opens a join link need not be a member of the workspace yet.
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([])),
		// Once the person is a member, the app's header reads these two for the workspace.
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership())),
		http.get("*/workspaces/acme/conversation", () => notFound()),
		// The link to the workspace preloads its landing page, which this test does not read.
		http.get("*/workspaces/acme/activity/*", () => notFound()),
	);
});

describe("team project join page", () => {
	it("shows the preview and joins nothing before the person acts", async () => {
		const calls = serveJoin();
		renderRouteAtWithRouter(LINK);

		await screen.findByText("Team Lighthouse", {}, ROUTE_RENDER_WAIT);
		expect(calls.preview).toStrictEqual([{ token: TOKEN }]);
		expect(calls.join).toStrictEqual([]);
	});

	it("names the workspace and says that joining makes a non-member a member of it", async () => {
		const calls = serveJoin();
		renderRouteAtWithRouter(LINK);

		await screen.findByText("Acme Lab", {}, ROUTE_RENDER_WAIT);
		await screen.findByText("Team Lighthouse");
		await screen.findByText(/also join this workspace/u);
		expect(calls.join).toStrictEqual([]);
	});

	it("links to the workspace only after the workspace list holds it", async () => {
		const listed: unknown[] = [];
		const listAnswer = deferred();
		let listRequestsAfterJoin = 0;
		const calls = serveJoin({
			join: () => {
				// From now on the server lists the workspace, and answers the list late.
				listed.push(workspaceListItem("acme", { displayName: "Acme Lab" }));
				server.use(
					http.get("*/workspaces", async () => {
						listRequestsAfterJoin += 1;
						await listAnswer.promise;
						return HttpResponse.json(listed);
					}),
				);
				return HttpResponse.json({ ...team, joinedAt: "2026-12-03T10:00:00Z" });
			},
		});
		// As in the app: the list that the sign-in gate read when the page opened is still fresh at the join.
		const { queryClient, router } = renderRouteAtWithRouter(
			LINK,
			testQueryClient({ staleTime: QUERY_STALE_TIME_MS }),
		);
		fireEvent.click(
			await screen.findByRole("button", { name: "Join team project" }, ROUTE_RENDER_WAIT),
		);

		await waitFor(() => expect(listRequestsAfterJoin).toBe(1));
		// The join succeeded, but the list that the workspace gate reads is not there yet.
		expect(screen.queryByRole("link", { name: "Open workspace" })).toBeNull();
		listAnswer.resolve();

		const open = await screen.findByRole("link", { name: "Open workspace" });
		expect(open.getAttribute("href")).toBe("/w/acme");
		expect(screen.getByRole("link", { name: "Open team project" }).getAttribute("href")).toBe(
			`/w/acme/team-projects/${team.teamId}`,
		);
		// The workspace gate reads this same list, so it finds the new member's workspace and stays on it.
		fireEvent.click(open);
		await waitFor(() => expect(router.state.location.pathname).toContain("/w/acme"));
		const gateList = await queryClient.query(workspaceListGateOptions());
		expect(gateList.map((workspace) => workspace.workspaceSlug)).toContain("acme");
		expect(calls.join).toStrictEqual([{ token: TOKEN }]);
	});

	it("reads the person's team projects in that workspace again after the join", async () => {
		serveJoin();
		const queryClient = testQueryClient({ staleTime: QUERY_STALE_TIME_MS });
		// Read before the join, and still fresh: the Teams page listed no team.
		const own = listMyTeamProjectsQueryKey({ path: { workspaceSlug: "acme" } });
		const elsewhere = listMyTeamProjectsQueryKey({ path: { workspaceSlug: "other" } });
		queryClient.setQueryData(own, []);
		queryClient.setQueryData(elsewhere, []);
		renderRouteAtWithRouter(LINK, queryClient);
		fireEvent.click(
			await screen.findByRole("button", { name: "Join team project" }, ROUTE_RENDER_WAIT),
		);

		await screen.findByRole("link", { name: "Open team project" });
		expect(queryClient.getQueryState(own)?.isInvalidated).toBe(true);
		expect(queryClient.getQueryState(elsewhere)?.isInvalidated).toBe(false);
	});

	it("still links to the workspace when the list cannot be read after the join", async () => {
		serveJoin({
			join: () => {
				server.use(http.get("*/workspaces", () => HttpResponse.error()));
				return HttpResponse.json({ ...team, joinedAt: "2026-12-03T10:00:00Z" });
			},
		});
		renderRouteAtWithRouter(LINK);

		fireEvent.click(
			await screen.findByRole("button", { name: "Join team project" }, ROUTE_RENDER_WAIT),
		);

		// The person did join, so the page must not say that it did not.
		await screen.findByRole("link", { name: "Open workspace" });
		expect(screen.queryByText("You did not join")).toBeNull();
	});

	it("takes the workspace list from after the join, not from a read that began before it", async () => {
		const early = deferred();
		let readsAfterJoin = 0;
		const calls = serveJoin({
			join: () => {
				server.use(
					http.get("*/workspaces", () => {
						readsAfterJoin += 1;
						return HttpResponse.json([workspaceListItem("acme", { displayName: "Acme Lab" })]);
					}),
				);
				return joined();
			},
		});
		const { queryClient } = renderRouteAtWithRouter(
			LINK,
			testQueryClient({ staleTime: QUERY_STALE_TIME_MS }),
		);
		const button = await screen.findByRole(
			"button",
			{ name: "Join team project" },
			ROUTE_RENDER_WAIT,
		);
		// A read of the list that began before the join and answers after it, with the list as it was.
		server.use(
			http.get(
				"*/workspaces",
				async () => {
					await early.promise;
					return HttpResponse.json([]);
				},
				{ once: true },
			),
		);
		void queryClient.query({ ...workspaceListGateOptions(), staleTime: 0 });
		fireEvent.click(button);

		await waitFor(() => expect(readsAfterJoin).toBe(1));
		early.resolve();

		await screen.findByRole("link", { name: "Open workspace" });
		const gateList = await queryClient.query(workspaceListGateOptions());
		expect(gateList.map((workspace) => workspace.workspaceSlug)).toContain("acme");
		expect(calls.join).toHaveLength(1);
	});

	it("sends one join for two activations that come before the page renders", async () => {
		const held = deferred();
		const calls = serveJoin({
			join: async () => {
				await held.promise;
				return joined();
			},
		});
		renderRouteAtWithRouter(LINK);
		const button = await screen.findByRole(
			"button",
			{ name: "Join team project" },
			ROUTE_RENDER_WAIT,
		);

		act(() => {
			button.click();
			button.click();
		});
		await screen.findByRole("button", { name: "Joining…" });
		held.resolve();

		await screen.findByRole("link", { name: "Open workspace" });
		expect(calls.join).toHaveLength(1);
	});

	it("says that the join is not confirmed, not that it failed, when no answer arrives, and joining again is safe", async () => {
		const calls = serveJoin();
		// The server may have joined the person before the answer got lost.
		server.use(http.post("*/team-project-joins/acme", () => HttpResponse.error(), { once: true }));
		renderRouteAtWithRouter(LINK);

		fireEvent.click(
			await screen.findByRole("button", { name: "Join team project" }, ROUTE_RENDER_WAIT),
		);

		await screen.findByText("We could not confirm that you joined");
		expect(screen.queryByText("You did not join")).toBeNull();
		fireEvent.click(screen.getByRole("button", { name: "Join team project" }));
		await screen.findByRole("link", { name: "Open workspace" });
		expect(calls.join).toHaveLength(1);
	});

	it("says that the person did not join when the server answers that another change got in the way", async () => {
		serveJoin({
			join: () => HttpResponse.json({ status: 409, title: "Conflict" }, { status: 409 }),
		});
		renderRouteAtWithRouter(LINK);

		fireEvent.click(
			await screen.findByRole("button", { name: "Join team project" }, ROUTE_RENDER_WAIT),
		);

		await screen.findByText("You did not join");
		expect(screen.queryByText("We could not confirm that you joined")).toBeNull();
		screen.getByRole("button", { name: "Join team project" });
	});

	it("links the newer join to the workspace when an older join's answer arrives after it", async () => {
		const olderAnswer = deferred();
		const listAnswer = deferred();
		let listReads = 0;
		serveJoin();
		// The first join to reach the server is the older one, and its answer comes last.
		server.use(
			http.post(
				JOIN_URL,
				async () => {
					await olderAnswer.promise;
					return joined();
				},
				{ once: true },
			),
		);
		const { router } = renderRouteAtWithRouter(
			LINK,
			testQueryClient({ staleTime: QUERY_STALE_TIME_MS }),
		);
		fireEvent.click(
			await screen.findByRole("button", { name: "Join team project" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByRole("button", { name: "Joining…" });
		await router.navigate({ href: `/join/acme#${OTHER}` });
		const newer = await screen.findByRole("button", { name: "Join team project" });
		// From now on the server lists the workspace, and answers the list late.
		server.use(
			http.get("*/workspaces", async () => {
				listReads += 1;
				await listAnswer.promise;
				return HttpResponse.json([workspaceListItem("acme", { displayName: "Acme Lab" })]);
			}),
		);
		fireEvent.click(newer);
		await waitFor(() => expect(listReads).toBe(1));

		// The older join's answer stops the newer join's read, and reads the list itself.
		olderAnswer.resolve();
		await waitFor(() => expect(listReads).toBe(2));
		await nextFrame();
		expect(screen.queryByRole("link", { name: "Open workspace" })).toBeNull();
		listAnswer.resolve();

		const open = await screen.findByRole("link", { name: "Open workspace" });
		fireEvent.click(open);
		await waitFor(() => expect(router.state.location.pathname).toContain("/w/acme"));
	});

	it("keeps saying that the join is not confirmed when a later attempt gets an answer below 500", async () => {
		const secondAnswer = deferred();
		serveJoin({
			join: async () => {
				await secondAnswer.promise;
				return HttpResponse.json({ status: 409, title: "Conflict" }, { status: 409 });
			},
		});
		// The first attempt gets no answer, and the server may have joined the person.
		server.use(http.post(JOIN_URL, () => HttpResponse.error(), { once: true }));
		renderRouteAtWithRouter(LINK);
		fireEvent.click(
			await screen.findByRole("button", { name: "Join team project" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByText("We could not confirm that you joined");

		fireEvent.click(screen.getByRole("button", { name: "Join team project" }));
		await screen.findByRole("button", { name: "Joining…" });
		secondAnswer.resolve();

		await screen.findByRole("button", { name: "Join team project" });
		screen.getByText("We could not confirm that you joined");
		expect(screen.queryByText("You did not join")).toBeNull();
	});

	it("shows no detail of a later answer below 500 under the title that says the join is not confirmed", async () => {
		const secondAnswer = deferred();
		serveJoin({
			join: async () => {
				await secondAnswer.promise;
				return HttpResponse.json(
					{ status: 409, title: "Conflict", detail: "Another change got in the way" },
					{ status: 409 },
				);
			},
		});
		// The first attempt gets no answer, and the server may have joined the person.
		server.use(http.post(JOIN_URL, () => HttpResponse.error(), { once: true }));
		renderRouteAtWithRouter(LINK);
		fireEvent.click(
			await screen.findByRole("button", { name: "Join team project" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByText("We could not confirm that you joined");

		fireEvent.click(screen.getByRole("button", { name: "Join team project" }));
		await screen.findByRole("button", { name: "Joining…" });
		secondAnswer.resolve();

		await screen.findByRole("button", { name: "Join team project" });
		screen.getByText("We could not confirm that you joined");
		screen.getByText("The server did not confirm your membership.");
		expect(screen.queryByText("Another change got in the way")).toBeNull();
	});

	it("sends no second join from a reopened page once the first join has answered", async () => {
		const firstArrived = deferred();
		const firstAnswer = deferred();
		const calls = serveJoin();
		const sent: unknown[] = [];
		server.use(
			http.post(JOIN_URL, async ({ request }) => {
				sent.push(await request.json());
				firstArrived.resolve();
				await firstAnswer.promise;
				return joined();
			}),
		);
		const { queryClient, router } = renderRouteAtWithRouter(LINK);
		fireEvent.click(
			await screen.findByRole("button", { name: "Join team project" }, ROUTE_RENDER_WAIT),
		);
		await firstArrived.promise;
		const confirmation = router.state.location.href;

		// The person leaves the page and opens the same link again while the first join is in flight.
		cleanup();
		renderRouteAtWithRouter(confirmation, queryClient);
		fireEvent.click(
			await screen.findByRole("button", { name: "Join team project" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByRole("button", { name: "Joining…" });
		await nextFrame();
		await nextFrame();
		expect(sent).toHaveLength(1);
		firstAnswer.resolve();

		// This arrival has joined, so the queued join sends nothing.
		await screen.findByRole("link", { name: "Open workspace" });
		await waitFor(() => expect(queryClient.isMutating()).toBe(0));
		expect(sent).toStrictEqual([{ token: TOKEN }]);
		expect(calls.join).toStrictEqual([]);
		screen.getByText("Team Lighthouse");
	});

	it("does not spin in microtasks when the cached workspace list is dated after the clock", async () => {
		let listRequests = 0;
		serveJoin({
			join: () => {
				server.use(
					http.get("*/workspaces", () => {
						listRequests += 1;
						return HttpResponse.json([workspaceListItem("acme", { displayName: "Acme Lab" })]);
					}),
				);
				return joined();
			},
		});
		const { queryClient } = renderRouteAtWithRouter(LINK);
		const button = await screen.findByRole(
			"button",
			{ name: "Join team project" },
			ROUTE_RENDER_WAIT,
		);
		// As after the clock stepped back: the list was read "later" than now, so it counts as fresh at once.
		queryClient.setQueryData(listWorkspacesQueryKey(), [], {
			// oxlint-disable-next-line no-restricted-properties -- The query reads wall-clock time.
			updatedAt: Date.now() + 24 * 60 * 60_000,
		});
		// An endless loop of resolved reads would freeze the worker, so the spy ends it after a few reads.
		const read = queryClient.query.bind(queryClient);
		let reads = 0;
		vi.spyOn(queryClient, "query").mockImplementation(async (options) => {
			reads += 1;
			assert(reads <= 50, "the page read the workspace list in a loop without a request");
			return read(options);
		});

		fireEvent.click(button);

		const open = await screen.findByRole("link", { name: "Open workspace" });
		expect(open.getAttribute("href")).toBe("/w/acme");
		expect(listRequests).toBe(1);
	});

	it("ignores the join of another account at the same address and asks it to open the link again", async () => {
		const calls = serveJoin();
		const { router } = renderRouteAtWithRouter(LINK);
		fireEvent.click(
			await screen.findByRole("button", { name: "Join team project" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByRole("link", { name: "Open workspace" });
		const confirmation = router.state.location.href;

		// Another account signs in in the same tab and goes back to the same address.
		cleanup();
		server.use(
			http.get("*/user", () => HttpResponse.json({ ...currentUser, id: ANOTHER_ACCOUNT_ID })),
		);
		renderRouteAtWithRouter(confirmation);

		await findReopen();
		expect(screen.queryByText("Team Lighthouse")).toBeNull();
		expect(screen.queryByText(/You joined/u)).toBeNull();
		expect(screen.queryByRole("link", { name: "Open workspace" })).toBeNull();
		expect(calls.preview).toHaveLength(1);
		expect(calls.join).toHaveLength(1);
	});

	it("still says that the person joined when the page opens again after the join", async () => {
		const calls = serveJoin();
		const { router } = renderRouteAtWithRouter(LINK);
		fireEvent.click(
			await screen.findByRole("button", { name: "Join team project" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByRole("link", { name: "Open workspace" });
		const { arrival } = router.state.location.search;
		const confirmation = router.state.location.href;

		// A reload: a new page, a new query client, the same tab and the same address.
		cleanup();
		renderRouteAtWithRouter(confirmation);

		const open = await screen.findByRole("link", { name: "Open workspace" }, ROUTE_RENDER_WAIT);
		expect(open.getAttribute("href")).toBe("/w/acme");
		screen.getByText("Team Lighthouse");
		expect(screen.queryByText(REFUSED)).toBeNull();
		expect(calls.preview).toHaveLength(1);
		expect(calls.join).toHaveLength(1);
		expect(readJoinToken("acme", arrival)).toBeUndefined();
		expect(stored(sessionStorage)).not.toContain(TOKEN);
	});

	it("never sends a token that outlived its lifetime while the preview stayed open", async () => {
		vi.useFakeTimers({ toFake: ["Date"] });
		onTestFinished(() => {
			vi.useRealTimers();
		});
		const calls = serveJoin();
		renderRouteAtWithRouter(LINK);
		const button = await screen.findByRole(
			"button",
			{ name: "Join team project" },
			ROUTE_RENDER_WAIT,
		);

		vi.setSystemTime(AFTER_LIFETIME);
		fireEvent.click(button);

		await findReopen();
		expect(calls.join).toStrictEqual([]);
		expect(stored(sessionStorage)).not.toContain(TOKEN);
	});

	it("sends no preview when the token expired between the first render and the effect", async () => {
		vi.useFakeTimers({ toFake: ["Date"] });
		onTestFinished(() => {
			vi.useRealTimers();
		});
		const calls = serveJoin();
		const arrival = storeJoinToken("acme", TOKEN);
		// The render reads the token, and the clock passes its lifetime right after that read.
		const readAtRender = joinToken.readJoinToken;
		vi.spyOn(joinToken, "readJoinToken").mockImplementationOnce((...args) => {
			const value = readAtRender(...args);
			vi.setSystemTime(AFTER_LIFETIME);
			return value;
		});
		renderRouteAtWithRouter(`${PAGE}?arrival=${arrival}`);

		await findReopen();
		expect(calls.preview).toStrictEqual([]);
		expect(stored(sessionStorage)).not.toContain(TOKEN);
	});

	it("never sends a token that outlived its lifetime on a retry of the preview", async () => {
		vi.useFakeTimers({ toFake: ["Date"] });
		onTestFinished(() => {
			vi.useRealTimers();
		});
		const calls = serveJoin({
			preview: () => HttpResponse.json({ status: 503, title: "Unavailable" }, { status: 503 }),
		});
		renderRouteAtWithRouter(LINK);
		const retry = await screen.findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT);

		vi.setSystemTime(AFTER_LIFETIME);
		fireEvent.click(retry);

		await findReopen();
		expect(calls.preview).toStrictEqual([{ token: TOKEN }]);
	});

	it("joins once when the person selects Join, then links to the workspace", async () => {
		const calls = serveJoin();
		renderRouteAtWithRouter(LINK);

		fireEvent.click(
			await screen.findByRole("button", { name: "Join team project" }, ROUTE_RENDER_WAIT),
		);

		const open = await screen.findByRole("link", { name: "Open workspace" });
		expect(open.getAttribute("href")).toBe("/w/acme");
		expect(calls.join).toStrictEqual([{ token: TOKEN }]);
		expect(calls.preview).toHaveLength(1);
	});

	it("says only that the link does not work when the server refuses it", async () => {
		serveJoin({ preview: notFound });
		renderRouteAtWithRouter(LINK);

		await screen.findByText(REFUSED, {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByText(REOPEN)).toBeNull();
		expect(screen.queryByText("Team Lighthouse")).toBeNull();
	});

	it.each([
		["unknown or expired", 404],
		["malformed", 400],
	])("says only that the link does not work for a %s token (%i)", async (_kind, status) => {
		serveJoin({
			preview: () => HttpResponse.json({ status }, { status }),
		});
		renderRouteAtWithRouter(LINK);

		await screen.findByText(REFUSED, {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "Join team project" })).toBeNull();
		expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
	});

	it("says the same when the link stops working between the preview and the join", async () => {
		serveJoin({ join: notFound });
		renderRouteAtWithRouter(LINK);

		fireEvent.click(
			await screen.findByRole("button", { name: "Join team project" }, ROUTE_RENDER_WAIT),
		);

		await screen.findByText(REFUSED);
		expect(screen.queryByRole("button", { name: "Join team project" })).toBeNull();
	});

	it("starts a second link to the same workspace fresh, without the first link's join", async () => {
		const calls = serveJoin();
		const { router } = renderRouteAtWithRouter(LINK);
		fireEvent.click(
			await screen.findByRole("button", { name: "Join team project" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByRole("link", { name: "Open workspace" });

		await router.navigate({ href: `/join/acme#${OTHER}` });

		await screen.findByRole("button", { name: "Join team project" });
		expect(calls.preview).toStrictEqual([{ token: TOKEN }, { token: OTHER }]);
		expect(calls.join).toStrictEqual([{ token: TOKEN }]);
	});
});

// One test per row of the case table in the pull request: the token out of every URL.
describe("team project join token", () => {
	it("leaves the URL and the history before any gate runs", async () => {
		serveJoin();
		const { router } = renderRouteAtWithRouter(LINK);

		await screen.findByText("Team Lighthouse", {}, ROUTE_RENDER_WAIT);
		// Sign-in, consent, a passkey step and an expired session all copy this address.
		expect(router.state.location.pathname).toBe(PAGE);
		expect(router.state.location.href).not.toContain(TOKEN);
		expect(router.history).toHaveLength(1);
	});

	it("goes to no sign-in URL, request URL, cookie or local storage while signed out", async () => {
		server.use(unauthenticatedUser);
		const urls = recordRequestUrls();
		const { router } = renderRouteAtWithRouter(LINK);

		await screen.findByRole("heading", { level: 1 }, ROUTE_RENDER_WAIT);
		expect(router.state.location.pathname).toBe("/login");
		expect(router.state.location.search.returnTo).toMatch(
			/^\/join\/acme\/confirm\?arrival=[0-9a-f-]{36}$/u,
		);
		expect(urls.filter((url) => url.includes(TOKEN))).toStrictEqual([]);
		// Session storage belongs to this tab and this origin; local storage and cookies do not.
		expect(stored(sessionStorage)).toContain(TOKEN);
		expect(stored(localStorage)).not.toContain(TOKEN);
		expect(document.cookie).not.toContain(TOKEN);
	});

	it("opens the preview after sign-in returns to the page, with the token only in a body", async () => {
		server.use(unauthenticatedUser);
		const signedOut = renderRouteAtWithRouter(LINK);
		await screen.findByRole("heading", { level: 1 }, ROUTE_RENDER_WAIT);
		const { returnTo } = signedOut.router.state.location.search;
		cleanup();
		// The server sends the signed-in browser back to the address that sign-in was given.
		server.resetHandlers();
		server.use(http.get("*/workspaces", () => HttpResponse.json([])));
		const calls = serveJoin();
		const urls = recordRequestUrls();
		assert(typeof returnTo === "string");
		renderRouteAtWithRouter(returnTo);

		await screen.findByText("Team Lighthouse", {}, ROUTE_RENDER_WAIT);
		expect(calls.preview).toStrictEqual([{ token: TOKEN }]);
		expect(calls.join).toStrictEqual([]);
		expect(urls.filter((url) => url.includes(TOKEN))).toStrictEqual([]);
	});

	it("is forgotten after the join", async () => {
		serveJoin();
		renderRouteAtWithRouter(LINK);
		fireEvent.click(
			await screen.findByRole("button", { name: "Join team project" }, ROUTE_RENDER_WAIT),
		);

		await screen.findByRole("link", { name: "Open workspace" });
		expect(stored(sessionStorage)).not.toContain(TOKEN);
	});

	it("is forgotten when the server refuses it", async () => {
		serveJoin({ preview: notFound });
		renderRouteAtWithRouter(LINK);

		await screen.findByText(REFUSED, {}, ROUTE_RENDER_WAIT);
		expect(stored(sessionStorage)).not.toContain(TOKEN);
	});

	it("is forgotten when a link without a token opens, so an abandoned sign-in leaves nothing", async () => {
		storeJoinToken("acme", OTHER);
		const calls = serveJoin();
		renderRouteAtWithRouter("/join/acme");

		await findReopen();
		expect(calls.preview).toStrictEqual([]);
		expect(stored(sessionStorage)).not.toContain(OTHER);
	});

	it("never serves another workspace's link", async () => {
		const arrival = storeJoinToken("other", OTHER);
		const calls = serveJoin();
		renderRouteAtWithRouter(`${PAGE}?arrival=${arrival}`);

		await findReopen();
		expect(calls.preview).toStrictEqual([]);
	});

	it("is not used once it is older than its lifetime", async () => {
		sessionStorage.setItem(
			"hephaestus-team-join:acme",
			JSON.stringify({ token: TOKEN, arrival: OLD_ARRIVAL, storedAt: 0 }),
		);
		const calls = serveJoin();
		renderRouteAtWithRouter(`${PAGE}?arrival=${OLD_ARRIVAL}`);

		await findReopen();
		expect(calls.preview).toStrictEqual([]);
		expect(stored(sessionStorage)).not.toContain(TOKEN);
	});

	it("never previews a newer link when the person goes back to an older arrival", async () => {
		const calls = serveJoin();
		const { router } = renderRouteAtWithRouter(LINK);
		await screen.findByText("Team Lighthouse", {}, ROUTE_RENDER_WAIT);
		const first = router.state.location.href;
		await router.navigate({ href: `/join/acme#${OTHER}` });
		await screen.findByRole("button", { name: "Join team project" });

		await router.navigate({ href: first });

		await findReopen();
		expect(calls.preview).toStrictEqual([{ token: TOKEN }, { token: OTHER }]);
	});

	it("keeps a newer link's token when a late answer for an older link arrives", async () => {
		const late = deferred();
		serveJoin();
		// The first link's preview answers late, after the second link opened.
		server.use(
			http.post(
				"*/team-project-joins/acme/preview",
				async () => {
					await late.promise;
					return notFound();
				},
				{ once: true },
			),
		);
		const { router, queryClient } = renderRouteAtWithRouter(LINK);
		await waitFor(() => expect(router.state.location.pathname).toBe(PAGE), ROUTE_RENDER_WAIT);
		await router.navigate({ href: `/join/acme#${OTHER}` });
		await screen.findByRole("button", { name: "Join team project" }, ROUTE_RENDER_WAIT);
		const { arrival } = router.state.location.search;

		late.resolve();

		// The older preview has settled, and its refusal has run, once no mutation is in flight.
		await waitFor(() => expect(queryClient.isMutating()).toBe(0));
		expect(readJoinToken("acme", arrival)).toBe(OTHER);
	});

	it("keeps two links opened in the same millisecond apart", async () => {
		vi.useFakeTimers({ toFake: ["Date"] });
		onTestFinished(() => {
			vi.useRealTimers();
		});
		serveJoin();
		const { router } = renderRouteAtWithRouter(LINK);
		await screen.findByText("Team Lighthouse", {}, ROUTE_RENDER_WAIT);
		const first = router.state.location.search.arrival;
		await router.navigate({ href: `/join/acme#${OTHER}` });
		await screen.findByRole("button", { name: "Join team project" });
		const second = router.state.location.search.arrival;

		expect(first).not.toBe(second);
		expect(readJoinToken("acme", first)).toBeUndefined();
		expect(readJoinToken("acme", second)).toBe(OTHER);
	});
});
