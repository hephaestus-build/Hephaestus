import type { QueryClient } from "@tanstack/react-query";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type HttpResponseResolver } from "msw";
import { beforeAll, describe, expect, it, onTestFinished } from "vitest";
import {
	exampleReference,
	exampleTeam,
	exampleWireReference,
} from "@/stories/integrations/test-data";
import { toWire } from "@/test/to-wire";

import { getAllTeamsQueryKey, getWorkspaceQueryKey } from "@/api/@tanstack/react-query.gen";
import type { RepositoryInfo, TeamInfo } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { currentUser } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { QUERY_STALE_TIME_MS } from "@/runtime/tanstack-query/query-defaults";
import { type Deferred, deferred, pending } from "@/test/async";
import { expectPendingRetry } from "@/test/read-retry";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/w/acme/admin/teams"), ROUTE_RENDER_WAIT.timeout);

const SETTLE = { timeout: 5000 };

const WEB = {
	id: 21,
	reference: exampleWireReference({
		kind: "scm.repository",
		provider: "GITHUB",
		id: "21",
		title: "acme/web",
		url: "https://github.com/acme/web",
	}),
} satisfies Wire<RepositoryInfo>;

/** What the server holds for acme's two teams, which the tests change. */
interface AcmeState {
	teamHidden: boolean;
	backendHidden: boolean;
}

function team(id: number, name: string, overrides: Partial<Wire<TeamInfo>> = {}): Wire<TeamInfo> {
	return {
		...toWire(
			exampleTeam({
				id,
				reference: exampleReference({
					kind: "team",
					provider: "GITHUB",
					id: String(id),
					title: name,
				}),
				slug: name.toLowerCase().replaceAll(" ", "-"),
				hidden: false,
				members: [],
				membershipCount: 0,
				repoPermissionCount: 0,
				repositories: [],
			}),
		),
		...overrides,
	};
}

function acmeTeams({ teamHidden, backendHidden }: AcmeState): Wire<TeamInfo>[] {
	return [
		team(1, "Frontend Team", { hidden: teamHidden, repositories: [WEB] }),
		team(3, "Backend Team", { hidden: backendHidden }),
	];
}

const HIDE_FRONTEND = "Hide Frontend Team · GitHub from workspace activity";
const SHOW_FRONTEND = "Show Frontend Team · GitHub in workspace activity";
const HIDE_BACKEND = "Hide Backend Team · GitHub from workspace activity";
const SHOW_BACKEND = "Show Backend Team · GitHub in workspace activity";

/** Beta's own team: rows of one workspace must never stand in for the other's. */
const BETA_TEAMS = [team(2, "Platform Team")];

const ACME = workspaceListItem("acme", { id: 1 });
const BETA = workspaceListItem("beta", { id: 2 });

const BETA_TEAMS_KEY = getAllTeamsQueryKey({ path: { workspaceSlug: "beta" } });

/** The production client's freshness: an unchanged read is not asked for again within 30 s. */
function productionClient() {
	return testQueryClient({ staleTime: QUERY_STALE_TIME_MS });
}

/**
 * Two workspaces an admin administers. Acme's teams answer from `state`, and `holdAcme` keeps later
 * reads waiting until the test releases them. Beta is read once: a later read could only come from
 * acme's change, so it never answers and stays visible as a read in flight.
 */
function serveTwoWorkspaces(state: AcmeState) {
	const reads = { acme: 0, beta: 0 };
	let gate: Promise<void> = Promise.resolve();
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([ACME, BETA])),
		http.get("*/workspaces/acme", () => HttpResponse.json(ACME)),
		http.get("*/workspaces/beta", () => HttpResponse.json(BETA)),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/members", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/teams", async () => {
			reads.acme += 1;
			await gate;
			return HttpResponse.json(acmeTeams(state));
		}),
		http.get("*/workspaces/beta/teams", async () => {
			reads.beta += 1;
			return reads.beta === 1 ? HttpResponse.json(BETA_TEAMS) : pending<Response>();
		}),
	);
	return {
		reads,
		holdAcme: (): Deferred<void> => {
			const held = deferred();
			gate = held.promise;
			return held;
		},
	};
}

async function openWorkspace(
	router: ReturnType<typeof renderRouteAtWithRouter>["router"],
	workspaceSlug: string,
) {
	await act(async () => {
		await router.navigate({ to: "/w/$workspaceSlug/admin/teams", params: { workspaceSlug } });
	});
}

const failed = () =>
	HttpResponse.json({ status: 500, title: "Internal Server Error" }, { status: 500 });

describe("a team change belongs to its workspace", () => {
	it.each([
		{ status: 200, saved: true, errors: 0, settledName: SHOW_FRONTEND },
		{ status: 500, saved: false, errors: 1, settledName: HIDE_FRONTEND },
	])(
		"shows the saved visibility while the request runs ($status)",
		async ({ status, saved, errors, settledName }) => {
			const user = userEvent.setup();
			const response = deferred();
			const writes: unknown[] = [];
			const state = { teamHidden: false, backendHidden: false };
			serveTwoWorkspaces(state);
			server.use(
				http.patch("*/workspaces/acme/teams/1/visibility", async ({ request }) => {
					writes.push(await request.json());
					await response.promise;
					state.teamHidden = saved;
					return new HttpResponse(null, { status });
				}),
			);
			const { queryClient } = renderRouteAtWithRouter("/w/acme/admin/teams", productionClient());
			const button = await screen.findByRole("button", { name: HIDE_FRONTEND }, ROUTE_RENDER_WAIT);
			try {
				await user.click(button);
				await waitFor(() => expect(writes).toStrictEqual([{ hidden: true }]));
				expect(screen.queryByRole("button", { name: SHOW_FRONTEND })).toBeNull();
				expect(button.getAttribute("aria-busy")).toBe("true");
				await user.click(button);
			} finally {
				response.resolve();
			}
			await waitFor(() => expect(queryClient.isMutating()).toBe(0));
			await waitFor(() =>
				expect(screen.queryAllByText("We could not update team visibility")).toHaveLength(errors),
			);
			expect(button.getAttribute("title")).toBe(settledName);
			expect(writes).toHaveLength(1);
		},
	);

	it.each([
		{ status: 200, saved: true, errors: 0, settledName: SHOW_FRONTEND },
		{ status: 500, saved: false, errors: 1, settledName: HIDE_FRONTEND },
	])(
		"settles a change in its own workspace after the admin switched, and leaves the other alone ($status)",
		async ({ status, saved, errors, settledName }) => {
			const user = userEvent.setup();
			const response = deferred();
			const changes: string[] = [];
			const state = { teamHidden: false, backendHidden: false };
			serveTwoWorkspaces(state);
			server.use(
				http.patch("*/workspaces/acme/teams/1/visibility", async ({ request }) => {
					changes.push(new URL(request.url).pathname);
					await response.promise;
					state.teamHidden = saved;
					return new HttpResponse(null, { status });
				}),
			);
			const { router, queryClient } = renderRouteAtWithRouter(
				"/w/acme/admin/teams",
				productionClient(),
			);
			try {
				await user.click(
					await screen.findByRole("button", { name: HIDE_FRONTEND }, ROUTE_RENDER_WAIT),
				);
				await waitFor(() => expect(changes).toHaveLength(1));
				await openWorkspace(router, "beta");
				await screen.findByRole("heading", { name: /Platform Team/u }, ROUTE_RENDER_WAIT);

				await act(async () => {
					response.resolve();
				});
				await waitFor(() => expect(queryClient.isMutating()).toBe(0));
				// Beta keeps its own team: acme's rows never stand in for it, and it is not read again.
				screen.getByRole("heading", { name: /Platform Team/u });
				expect(screen.queryByRole("heading", { name: /Frontend Team/u })).toBeNull();
				expect(queryClient.getQueryData<TeamInfo[]>(BETA_TEAMS_KEY)).toMatchObject(BETA_TEAMS);
				expect(queryClient.getQueryState(BETA_TEAMS_KEY)).toMatchObject({
					fetchStatus: "idle",
					isInvalidated: false,
				});
				// A failure is said, and said to be acme's.
				await waitFor(
					() =>
						expect(screen.queryAllByText("We could not update team visibility")).toHaveLength(
							errors,
						),
					SETTLE,
				);
				expect(screen.queryAllByText(/In workspace acme\.$/u)).toHaveLength(errors);

				// Back within the freshness window, acme shows the team as the server now has it.
				await openWorkspace(router, "acme");
				await screen.findByRole("button", { name: settledName }, SETTLE);
			} finally {
				response.resolve();
			}
		},
	);

	it("keeps a newer change through an older failed one, and reads the teams again", async () => {
		const user = userEvent.setup();
		const frontendReply = deferred<Response>();
		const backendReply = deferred<Response>();
		const state = { teamHidden: false, backendHidden: false };
		const acme = serveTwoWorkspaces(state);
		server.use(
			http.patch("*/workspaces/acme/teams/1/visibility", async () => frontendReply.promise),
			http.patch("*/workspaces/acme/teams/3/visibility", async () => backendReply.promise),
		);
		const { queryClient } = renderRouteAtWithRouter("/w/acme/admin/teams", productionClient());
		try {
			await user.click(
				await screen.findByRole("button", { name: HIDE_FRONTEND }, ROUTE_RENDER_WAIT),
			);
			await user.click(screen.getByRole("button", { name: HIDE_BACKEND }));
			await waitFor(() => expect(queryClient.isMutating()).toBe(2));

			const refetch = acme.holdAcme();
			const readsBefore = acme.reads.acme;
			await act(async () => {
				frontendReply.resolve(failed());
			});
			// The failed write refreshes its workspace while the newer write is still pending.
			await waitFor(() => expect(acme.reads.acme).toBeGreaterThan(readsBefore), SETTLE);
			await screen.findByText("We could not update team visibility", undefined, SETTLE);
			refetch.resolve();
			await screen.findByRole("button", { name: HIDE_FRONTEND }, SETTLE);
			screen.getByRole("button", { name: HIDE_BACKEND });

			state.backendHidden = true;
			await act(async () => {
				backendReply.resolve(new HttpResponse(null, { status: 200 }));
			});
			await waitFor(() => expect(queryClient.isMutating()).toBe(0));
			await screen.findByRole("button", { name: SHOW_BACKEND }, SETTLE);
			screen.getByRole("button", { name: HIDE_FRONTEND });
		} finally {
			frontendReply.resolve(failed());
			backendReply.resolve(new HttpResponse(null, { status: 200 }));
		}
	});
});

/**
 * Acme's teams answer with the status the test last chose, from `state`, after `hold` settles. Every
 * change the admin sends is recorded, so a read that changes nothing can show it sent nothing.
 */
function serveAcmeRead(state: AcmeState) {
	serveTwoWorkspaces(state);
	const read: { count: number; status: 200 | 403 | 503; hold: Promise<unknown> } = {
		count: 0,
		status: 200,
		hold: Promise.resolve(),
	};
	const changes: string[] = [];
	const record: HttpResponseResolver = ({ request }) => {
		changes.push(`${request.method} ${new URL(request.url).pathname}`);
		return new HttpResponse(null, { status: 200 });
	};
	server.use(
		http.get("*/workspaces/acme/teams", async () => {
			read.count += 1;
			await read.hold;
			return read.status === 200
				? HttpResponse.json(acmeTeams(state))
				: HttpResponse.json(
						{ status: read.status, title: "Request failed" },
						{ status: read.status },
					);
		}),
		http.post("*/workspaces/acme/*", record),
		http.delete("*/workspaces/acme/*", record),
	);
	return { read, changes };
}

/** Reads acme's teams again through their generated key, as a returning admin does. */
async function rereadAcme(queryClient: QueryClient) {
	await act(async () => {
		await queryClient.invalidateQueries({
			queryKey: getAllTeamsQueryKey({ path: { workspaceSlug: "acme" } }),
		});
	});
}

/** Nothing the refused read said, and no control that acts on it, stays on screen. */
function expectTeamsWithdrawn() {
	expect(screen.queryByRole("heading", { name: /Frontend Team/u })).toBeNull();
	expect(screen.queryByText("acme/web")).toBeNull();
	expect(screen.queryByRole("button", { name: HIDE_FRONTEND })).toBeNull();
	expect(screen.queryByText("We could not refresh teams")).toBeNull();
	expect(screen.queryByText("No teams found")).toBeNull();
}

describe("a read of a workspace's teams", () => {
	it("keeps the teams and the search beside a failed refresh, until a read replaces them", async () => {
		const state = { teamHidden: false, backendHidden: false };
		const { read, changes } = serveAcmeRead(state);
		const { queryClient } = renderRouteAtWithRouter(
			"/w/acme/admin/teams?q=Frontend",
			productionClient(),
		);
		await screen.findByRole("heading", { name: /Frontend Team/u }, ROUTE_RENDER_WAIT);

		read.status = 503;
		await rereadAcme(queryClient);
		await screen.findByText("We could not refresh teams", undefined, SETTLE);
		screen.getByRole("heading", { name: /Frontend Team/u });
		expect(screen.getByLabelText<HTMLInputElement>("Search teams").value).toBe("Frontend");
		screen.getByRole("button", { name: "Retry" });
		expect(screen.queryByText("We could not load teams")).toBeNull();

		const held = deferred();
		read.hold = held.promise;
		read.status = 200;
		state.teamHidden = true;
		const readsBeforeRefresh = read.count;
		void queryClient.refetchQueries({
			queryKey: getAllTeamsQueryKey({ path: { workspaceSlug: "acme" } }),
		});
		const retrying = await screen.findByRole("button", { name: "Retrying…" }, SETTLE);
		expect(retrying.getAttribute("aria-disabled")).toBe("true");
		screen.getByRole("heading", { name: /Frontend Team/u });
		expect(screen.getByLabelText<HTMLInputElement>("Search teams").value).toBe("Frontend");

		await act(async () => {
			held.resolve();
		});
		await screen.findByRole("button", { name: SHOW_FRONTEND }, SETTLE);
		expect(screen.queryByText("We could not refresh teams")).toBeNull();
		screen.getByRole("heading", { name: /Frontend Team/u });
		expect(read.count).toBe(readsBeforeRefresh + 1);
		expect(changes).toStrictEqual([]);
	});

	it("withdraws refused teams, also through a later outage, and shows only a fresh read", async () => {
		const user = userEvent.setup();
		const state = { teamHidden: false, backendHidden: false };
		const { read, changes } = serveAcmeRead(state);
		const { queryClient } = renderRouteAtWithRouter("/w/acme/admin/teams", productionClient());
		await screen.findByRole("heading", { name: /Frontend Team/u }, ROUTE_RENDER_WAIT);

		read.status = 403;
		await rereadAcme(queryClient);
		await screen.findByText("You do not have access to teams", undefined, SETTLE);
		expectTeamsWithdrawn();
		expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();

		read.status = 503;
		await rereadAcme(queryClient);
		await screen.findByText("We could not load teams", undefined, SETTLE);
		expectTeamsWithdrawn();

		read.status = 200;
		state.teamHidden = true;
		await user.click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByRole("heading", { name: /Frontend Team/u }, SETTLE);
		screen.getByRole("button", { name: SHOW_FRONTEND });
		expect(read.count).toBe(4);
		expect(changes).toStrictEqual([]);
	});

	it("says the teams could not be read, not that there are none, when the first read fails", async () => {
		const user = userEvent.setup();
		const { read } = serveAcmeRead({ teamHidden: false, backendHidden: false });
		read.status = 503;
		renderRouteAtWithRouter("/w/acme/admin/teams", productionClient());

		await screen.findByText("We could not load teams", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("No teams found")).toBeNull();
		expect(screen.queryByRole("heading", { name: /Frontend Team/u })).toBeNull();

		read.status = 200;
		await user.click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByRole("heading", { name: /Frontend Team/u }, SETTLE);
		expect(screen.queryByText("We could not load teams")).toBeNull();
	});
});

it("renders verified nonmember target teams and withdraws them when its workspace read is refused", async () => {
	const requests: string[] = [];
	server.use(
		http.get("*/user", () => HttpResponse.json(currentUser)),
		http.get("*/workspaces", () => HttpResponse.json([ACME])),
		http.get("*/workspaces/tutors", () =>
			HttpResponse.json(workspaceListItem("tutors", { displayName: "Tutors" })),
		),
		http.get("*/workspaces/tutors/members/me", () =>
			HttpResponse.json({ status: 403 }, { status: 403 }),
		),
		http.get("*/workspaces/tutors/connections/catalog", () => HttpResponse.json([])),
		http.get("*/workspaces/tutors/teams", ({ request }) => {
			requests.push(new URL(request.url).pathname);
			return HttpResponse.json([team(55, "Tutors Team")]);
		}),
	);
	const { router, queryClient } = renderRouteAtWithRouter("/w/tutors/admin/teams");
	await screen.findByRole("heading", { name: /Tutors Team/u }, ROUTE_RENDER_WAIT);
	expect(router.state.location.pathname).toBe("/w/tutors/admin/teams");
	screen.getByText("Tutors administration");
	expect(requests).toHaveLength(1);
	expect(requests[0]).toMatch(/\/workspaces\/tutors\/teams$/u);
	server.use(
		http.get("*/workspaces/tutors", () => HttpResponse.json({ status: 403 }, { status: 403 })),
	);
	await act(async () => {
		await queryClient.invalidateQueries({
			queryKey: getWorkspaceQueryKey({ path: { workspaceSlug: "tutors" } }),
		});
	});
	await within(screen.getByRole("main")).findByRole("alert");
	expect(screen.queryByRole("heading", { name: /Tutors Team/u })).toBeNull();
});

it("keeps Retry pending while the teams list loads again", async () => {
	const { read } = serveAcmeRead({ teamHidden: false, backendHidden: false });
	read.status = 503;
	renderRouteAtWithRouter("/w/acme/admin/teams", productionClient());
	await screen.findByText("We could not load teams", undefined, ROUTE_RENDER_WAIT);
	const retry = screen.getByRole("button", { name: "Retry" });

	const requested: string[] = [];
	const record = ({ request }: { request: Request }) => {
		requested.push(new URL(request.url).pathname);
	};
	server.events.on("request:start", record);
	onTestFinished(() => {
		server.events.removeListener("request:start", record);
	});
	const held = deferred();
	read.hold = held.promise;
	read.status = 200;
	try {
		await expectPendingRetry(retry, () => read.count);
	} finally {
		held.resolve();
	}
	// Retry reads again only the list that failed, not the workspace access that loaded.
	expect(requested).not.toContain("/api/workspaces");
	expect(requested).not.toContain("/api/workspaces/acme/members/me");
	await screen.findByRole("heading", { name: /Frontend Team/u }, ROUTE_RENDER_WAIT);
});
