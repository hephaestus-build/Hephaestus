import type { QueryClient } from "@tanstack/react-query";
import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type HttpResponseResolver } from "msw";
import { beforeAll, describe, expect, it, onTestFinished, vi } from "vitest";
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

const BUG = {
	id: 31,
	reference: exampleWireReference({
		kind: "scm.label",
		provider: "GITHUB",
		id: "31",
		title: "bug",
	}),
	color: "d73a4a",
};

const WEB = {
	id: 21,
	reference: exampleWireReference({
		kind: "scm.repository",
		provider: "GITHUB",
		id: "21",
		title: "acme/web",
		url: "https://github.com/acme/web",
	}),
	hiddenFromContributions: false,
	labels: [BUG],
} satisfies Wire<RepositoryInfo>;

/** What the server holds for acme's one team, which the tests change. */
interface AcmeState {
	teamHidden: boolean;
	repositoryHidden: boolean;
	labelled: boolean;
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
				labels: [],
				members: [],
				membershipCount: 0,
				repoPermissionCount: 0,
				repositories: [],
			}),
		),
		...overrides,
	};
}

function acmeTeams({ teamHidden, repositoryHidden, labelled }: AcmeState): Wire<TeamInfo>[] {
	const repository = { ...WEB, hiddenFromContributions: repositoryHidden };
	return [
		team(1, "Frontend Team", {
			hidden: teamHidden,
			repositories: [repository],
			labels: labelled ? [{ ...BUG, repository }] : [],
		}),
	];
}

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

type User = ReturnType<typeof userEvent.setup>;

async function openLabels(user: User) {
	await user.click(screen.getByRole("button", { name: "Configure labels for acme/web · GitHub" }));
}

describe("a team change belongs to its workspace", () => {
	it.each([
		{ status: 200, labelled: true, name: "Remove bug label", errors: 0 },
		{ status: 500, labelled: false, name: "Add bug label", errors: 1 },
	])(
		"keeps a label unselected until the server confirms the save ($status)",
		async ({ status, labelled, name, errors }) => {
			vi.useFakeTimers({ shouldAdvanceTime: true });
			onTestFinished(() => {
				vi.useRealTimers();
			});
			const user = userEvent.setup({ advanceTimers: vi.advanceTimersByTime });
			const state = { teamHidden: false, repositoryHidden: false, labelled: false };
			const response = deferred();
			const save = vi.fn();
			serveTwoWorkspaces(state);
			server.use(
				http.put("*/workspaces/acme/teams/1/labels/31", async () => {
					save();
					await response.promise;
					state.labelled = labelled;
					return HttpResponse.json(acmeTeams(state)[0], { status });
				}),
			);
			const { queryClient } = renderRouteAtWithRouter("/w/acme/admin/teams", productionClient());
			await screen.findByRole("heading", { name: /Frontend Team/u }, ROUTE_RENDER_WAIT);
			await openLabels(user);
			const toggle = await screen.findByRole("button", { name: "Add bug label" });
			try {
				await user.click(toggle);
				await waitFor(() => expect(save).toHaveBeenCalledOnce());
				// The UI SDK controlled-value warning is delayed by one second.
				await vi.advanceTimersByTimeAsync(1000);
				expect(toggle.getAttribute("aria-pressed")).toBe("false");
				expect(toggle.getAttribute("aria-busy")).toBe("true");
				await user.click(toggle);
				expect(save).toHaveBeenCalledOnce();
			} finally {
				response.resolve();
			}
			await waitFor(() => expect(queryClient.isMutating()).toBe(0));
			await waitFor(() =>
				expect(screen.queryAllByText("We could not update the team’s labels")).toHaveLength(errors),
			);
			const saved = await screen.findByRole("button", { name, pressed: labelled });
			expect(saved).toBe(toggle);
			expect(save).toHaveBeenCalledOnce();
		},
	);

	describe.each([
		{
			field: "teamHidden",
			path: "*/workspaces/acme/teams/1/visibility",
			hide: "Hide Frontend Team · GitHub from workspace activity",
			show: "Show Frontend Team · GitHub in workspace activity",
			error: "We could not update team visibility",
		},
		{
			field: "repositoryHidden",
			path: "*/workspaces/acme/teams/1/repositories/21/visibility",
			hide: "Hide acme/web · GitHub from contributions",
			show: "Show acme/web · GitHub in contributions",
			error: "We could not update repository visibility",
		},
	] as const)("$field visibility", ({ field, path, hide, show, error }) => {
		it.each([
			{ status: 200, saved: true, errors: 0 },
			{ status: 500, saved: false, errors: 1 },
		])(
			"shows the saved visibility while the request runs ($status)",
			async ({ status, saved, errors }) => {
				const user = userEvent.setup();
				const response = deferred();
				const writes: unknown[] = [];
				const state = { teamHidden: false, repositoryHidden: false, labelled: false };
				serveTwoWorkspaces(state);
				server.use(
					http.patch(path, async ({ request }) => {
						writes.push(await request.json());
						await response.promise;
						state[field] = saved;
						return new HttpResponse(null, { status });
					}),
				);
				const { queryClient } = renderRouteAtWithRouter("/w/acme/admin/teams", productionClient());
				const button = await screen.findByRole("button", { name: hide }, ROUTE_RENDER_WAIT);
				try {
					await user.click(button);
					await waitFor(() => expect(writes).toStrictEqual([{ hidden: true }]));
					expect(screen.queryByRole("button", { name: show })).toBeNull();
					expect(button.getAttribute("aria-busy")).toBe("true");
					await user.click(button);
				} finally {
					response.resolve();
				}
				await waitFor(() => expect(queryClient.isMutating()).toBe(0));
				await waitFor(() => expect(screen.queryAllByText(error)).toHaveLength(errors));
				expect(button.getAttribute("title")).toBe([hide, show][Number(saved)]);
				expect(writes).toHaveLength(1);
			},
		);
	});

	it.each([
		{
			change: "a team's visibility",
			serve: (resolver: HttpResponseResolver) =>
				http.patch("*/workspaces/acme/teams/1/visibility", resolver),
			start: async (user: User) => {
				await user.click(
					screen.getByRole("button", {
						name: "Hide Frontend Team · GitHub from workspace activity",
					}),
				);
			},
			notice: "We could not update team visibility",
			unchanged: async () => {
				await screen.findByRole(
					"button",
					{ name: "Hide Frontend Team · GitHub from workspace activity" },
					SETTLE,
				);
				expect(screen.queryByText("Hidden")).toBeNull();
			},
		},
		{
			change: "a repository's visibility",
			serve: (resolver: HttpResponseResolver) =>
				http.patch("*/workspaces/acme/teams/1/repositories/21/visibility", resolver),
			start: async (user: User) => {
				await user.click(
					screen.getByRole("button", { name: "Hide acme/web · GitHub from contributions" }),
				);
			},
			notice: "We could not update repository visibility",
			unchanged: async () => {
				await screen.findByRole(
					"button",
					{ name: "Hide acme/web · GitHub from contributions" },
					SETTLE,
				);
				expect(screen.queryByText("Hidden in contributions")).toBeNull();
			},
		},
		{
			change: "a team's labels",
			serve: (resolver: HttpResponseResolver) =>
				http.put("*/workspaces/acme/teams/1/labels/31", resolver),
			start: async (user: User) => {
				await openLabels(user);
				await user.click(await screen.findByRole("button", { name: "Add bug label" }));
			},
			notice: "We could not update the team’s labels",
			unchanged: async () => {
				await screen.findByRole(
					"button",
					{ name: "Configure labels for acme/web · GitHub" },
					SETTLE,
				);
				expect(screen.queryByText("bug")).toBeNull();
			},
		},
	])(
		"says a failed change of $change for its own workspace after the admin switched, and leaves the other alone",
		async ({ serve, start, notice, unchanged }) => {
			const user = userEvent.setup();
			const response = deferred<Response>();
			const changes: string[] = [];
			serveTwoWorkspaces({ teamHidden: false, repositoryHidden: false, labelled: false });
			server.use(
				serve(async ({ request }) => {
					changes.push(new URL(request.url).pathname);
					return response.promise;
				}),
			);
			const { router, queryClient } = renderRouteAtWithRouter(
				"/w/acme/admin/teams",
				productionClient(),
			);
			try {
				await screen.findByRole("heading", { name: /Frontend Team/u }, ROUTE_RENDER_WAIT);
				await start(user);
				await waitFor(() => expect(changes).toHaveLength(1));
				await openWorkspace(router, "beta");
				await screen.findByRole("heading", { name: /Platform Team/u }, ROUTE_RENDER_WAIT);

				await act(async () => {
					response.resolve(failed());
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
				// The failure is said, and said to be acme's.
				await screen.findByText(notice, undefined, SETTLE);
				screen.getByText(/In workspace acme\.$/u);

				// Back in acme, nothing shows the change that failed.
				await openWorkspace(router, "acme");
				await unchanged();
			} finally {
				response.resolve(failed());
			}
		},
	);

	it.each([
		{
			change: "adding",
			labelled: false,
			toggle: "Add bug label",
			serve: (resolver: HttpResponseResolver) =>
				http.put("*/workspaces/acme/teams/1/labels/31", resolver),
			settled: async () => {
				await screen.findByText("bug", undefined, SETTLE);
			},
		},
		{
			change: "removing",
			labelled: true,
			toggle: "Remove bug label",
			serve: (resolver: HttpResponseResolver) =>
				http.delete("*/workspaces/acme/teams/1/labels/31", resolver),
			settled: async () => {
				await waitFor(() => expect(screen.queryByText("bug")).toBeNull(), SETTLE);
			},
		},
	])(
		"reads acme's teams again after $change a label settles in another workspace",
		async ({ labelled, toggle, serve, settled }) => {
			const user = userEvent.setup();
			const response = deferred<Response>();
			const changes: string[] = [];
			const state = { teamHidden: false, repositoryHidden: false, labelled };
			serveTwoWorkspaces(state);
			server.use(
				serve(async ({ request }) => {
					changes.push(new URL(request.url).pathname);
					return response.promise;
				}),
			);
			const { router, queryClient } = renderRouteAtWithRouter(
				"/w/acme/admin/teams",
				productionClient(),
			);
			try {
				await screen.findByRole("heading", { name: /Frontend Team/u }, ROUTE_RENDER_WAIT);
				await openLabels(user);
				await user.click(await screen.findByRole("button", { name: toggle }));
				await waitFor(() => expect(changes).toHaveLength(1));
				await openWorkspace(router, "beta");
				await screen.findByRole("heading", { name: /Platform Team/u }, ROUTE_RENDER_WAIT);

				state.labelled = !labelled;
				await act(async () => {
					response.resolve(HttpResponse.json(acmeTeams(state)[0]));
				});
				await waitFor(() => expect(queryClient.isMutating()).toBe(0));
				expect(queryClient.getQueryState(BETA_TEAMS_KEY)).toMatchObject({
					fetchStatus: "idle",
					isInvalidated: false,
				});

				// Back within the freshness window, acme shows the label as the server now has it.
				await openWorkspace(router, "acme");
				await screen.findByRole("heading", { name: /Frontend Team/u }, ROUTE_RENDER_WAIT);
				await settled();
			} finally {
				response.resolve(failed());
			}
		},
	);

	it("keeps a newer change through an older failed one, and reads the teams again", async () => {
		const user = userEvent.setup();
		const teamReply = deferred<Response>();
		const repositoryReply = deferred<Response>();
		const state = { teamHidden: false, repositoryHidden: false, labelled: false };
		const acme = serveTwoWorkspaces(state);
		server.use(
			http.patch("*/workspaces/acme/teams/1/visibility", async () => teamReply.promise),
			http.patch(
				"*/workspaces/acme/teams/1/repositories/21/visibility",
				async () => repositoryReply.promise,
			),
		);
		const { queryClient } = renderRouteAtWithRouter("/w/acme/admin/teams", productionClient());
		try {
			await user.click(
				await screen.findByRole(
					"button",
					{ name: "Hide Frontend Team · GitHub from workspace activity" },
					ROUTE_RENDER_WAIT,
				),
			);
			await user.click(
				screen.getByRole("button", { name: "Hide acme/web · GitHub from contributions" }),
			);
			await waitFor(() => expect(queryClient.isMutating()).toBe(2));
			expect(screen.queryByText("Hidden in contributions")).toBeNull();

			const refetch = acme.holdAcme();
			const readsBefore = acme.reads.acme;
			await act(async () => {
				teamReply.resolve(failed());
			});
			// The failed team write refreshes its workspace while the repository write is still pending.
			await waitFor(() => expect(acme.reads.acme).toBeGreaterThan(readsBefore), SETTLE);
			expect(screen.queryByText("Hidden in contributions")).toBeNull();
			await screen.findByText("We could not update team visibility", undefined, SETTLE);

			refetch.resolve();
			await screen.findByRole(
				"button",
				{ name: "Hide Frontend Team · GitHub from workspace activity" },
				SETTLE,
			);
			expect(screen.queryByText("Hidden in contributions")).toBeNull();

			state.repositoryHidden = true;
			await act(async () => {
				repositoryReply.resolve(new HttpResponse(null, { status: 200 }));
			});
			await waitFor(() => expect(queryClient.isMutating()).toBe(0));
			screen.getByText("Hidden in contributions");
			screen.getByRole("button", { name: "Hide Frontend Team · GitHub from workspace activity" });
		} finally {
			teamReply.resolve(failed());
			repositoryReply.resolve(new HttpResponse(null, { status: 200 }));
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
	expect(screen.queryByRole("button", { name: "Add bug label" })).toBeNull();
	expect(
		screen.queryByRole("button", { name: "Configure labels for acme/web · GitHub" }),
	).toBeNull();
	expect(
		screen.queryByRole("button", { name: "Hide Frontend Team · GitHub from workspace activity" }),
	).toBeNull();
	expect(screen.queryByText("We could not refresh teams")).toBeNull();
	expect(screen.queryByText("No teams found")).toBeNull();
}

describe("a read of a workspace's teams", () => {
	it("keeps the teams, the open label picker and the search beside a failed refresh, until a read replaces them", async () => {
		const user = userEvent.setup();
		const state = { teamHidden: false, repositoryHidden: false, labelled: false };
		const { read, changes } = serveAcmeRead(state);
		const { queryClient } = renderRouteAtWithRouter(
			"/w/acme/admin/teams?q=Frontend",
			productionClient(),
		);
		await screen.findByRole("heading", { name: /Frontend Team/u }, ROUTE_RENDER_WAIT);
		await openLabels(user);
		await screen.findByRole("button", { name: "Add bug label" });

		read.status = 503;
		await rereadAcme(queryClient);
		await screen.findByText("We could not refresh teams", undefined, SETTLE);
		screen.getByRole("heading", { name: /Frontend Team/u });
		screen.getByRole("button", { name: "Add bug label" });
		expect(screen.getByLabelText<HTMLInputElement>("Search teams").value).toBe("Frontend");
		screen.getByRole("button", { name: "Retry" });
		expect(screen.queryByText("We could not load teams")).toBeNull();

		const held = deferred();
		read.hold = held.promise;
		read.status = 200;
		state.labelled = true;
		const readsBeforeRefresh = read.count;
		void queryClient.refetchQueries({
			queryKey: getAllTeamsQueryKey({ path: { workspaceSlug: "acme" } }),
		});
		const retrying = await screen.findByRole("button", { name: "Retrying…" }, SETTLE);
		expect(retrying.getAttribute("aria-disabled")).toBe("true");
		screen.getByRole("heading", { name: /Frontend Team/u });
		screen.getByRole("button", { name: "Add bug label" });
		expect(screen.getByLabelText<HTMLInputElement>("Search teams").value).toBe("Frontend");

		await act(async () => {
			held.resolve();
		});
		await screen.findByRole("button", { name: "Remove bug label" }, SETTLE);
		expect(screen.queryByText("We could not refresh teams")).toBeNull();
		screen.getByRole("heading", { name: /Frontend Team/u });
		expect(read.count).toBe(readsBeforeRefresh + 1);
		expect(changes).toStrictEqual([]);
	});

	it("withdraws refused teams and their open label picker, also through a later outage, and shows only a fresh read", async () => {
		const user = userEvent.setup();
		const state = { teamHidden: false, repositoryHidden: false, labelled: false };
		const { read, changes } = serveAcmeRead(state);
		const { queryClient } = renderRouteAtWithRouter("/w/acme/admin/teams", productionClient());
		await screen.findByRole("heading", { name: /Frontend Team/u }, ROUTE_RENDER_WAIT);
		await openLabels(user);
		await screen.findByRole("button", { name: "Add bug label" });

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
		state.repositoryHidden = true;
		await user.click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByRole("heading", { name: /Frontend Team/u }, SETTLE);
		screen.getByText("Hidden in contributions");
		expect(screen.queryByRole("button", { name: "Add bug label" })).toBeNull();
		expect(read.count).toBe(4);
		expect(changes).toStrictEqual([]);
	});

	it("says the teams could not be read, not that there are none, when the first read fails", async () => {
		const user = userEvent.setup();
		const { read } = serveAcmeRead({ teamHidden: false, repositoryHidden: false, labelled: false });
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
	const { read } = serveAcmeRead({ teamHidden: false, repositoryHidden: false, labelled: false });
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
