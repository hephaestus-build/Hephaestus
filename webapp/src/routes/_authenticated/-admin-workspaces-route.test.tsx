import type { QueryClient } from "@tanstack/react-query";
import { act, cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import {
	adminGetServerOperationsQueryKey,
	adminListWorkspacesQueryKey,
	getReviewQueueQueryKey,
	listMembershipsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type {
	AdminWorkspaceHealth,
	AdminWorkspaceView,
	AppointOwnerRequest,
	ServerOperations,
	ServerWorkspaceFlow,
	SilentMode,
	OffsetPageDtoWorkspaceMembership,
	WorkspaceMembership,
} from "@/api/types.gen";
import { zAppointOwnerRequest } from "@/api/zod.gen";
import { adminUsageReport, usageReport } from "@/areas/ai-models/admin/usage/fixtures";
import { busyReviewQueue, reviewQueueHead } from "@/areas/reviews/admin/practice-reviews/fixtures";
import type { Wire } from "@/lib/dates";
import { workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { orbitDetails } from "@/stories/server-fixtures";
import { deferred } from "@/test/async";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
} from "@/test/router-harness";

beforeAll(
	async () => loadRouteCode("/admin/workspaces", "/admin/workspaces/3", "/admin/workspaces/access"),
	ROUTE_RENDER_WAIT.timeout,
);

// The page is not workspace-scoped, so the reader belongs to no workspace here.
beforeEach(() => {
	server.use(
		http.get("*/workspaces", () => HttpResponse.json([])),
		http.get("*/admin/settings/silent-mode", () =>
			HttpResponse.json({ etag: "1", engaged: false } satisfies SilentMode),
		),
	);
});

const aet: Wire<AdminWorkspaceView> = {
	id: 1,
	workspaceSlug: "aet",
	displayName: "AET",
	status: "ACTIVE",
	accountLogin: "aet-org",
	providerType: "GITHUB",
	ownerLogin: "octocat",
	memberCount: 42,
	hasOwner: true,
	createdAt: "2026-01-15T00:00:00Z",
};

const fixtureWorkshop: Wire<AdminWorkspaceView> = {
	id: 2,
	workspaceSlug: "fixture-workshop",
	displayName: "Fixture Workshop",
	status: "SUSPENDED",
	accountLogin: "training.fixture.invalid/mobile",
	providerType: "GITLAB",
	memberCount: 0,
	hasOwner: true,
	createdAt: "2026-03-01T00:00:00Z",
};

const designLab: Wire<AdminWorkspaceView> = {
	id: 3,
	workspaceSlug: "design-lab",
	displayName: "Design Lab",
	status: "ACTIVE",
	accountLogin: "design-lab",
	providerType: "GITHUB",
	ownerLogin: "grace",
	memberCount: 5,
	hasOwner: true,
	createdAt: "2026-05-01T00:00:00Z",
};

const operations: Wire<ServerOperations> = {
	asOf: "2026-11-30T12:00:00Z",
	workspaces: [],
	days: [],
	stages: [],
	models: [],
	pools: [],
	inboxes: [],
};

function workspaceFlow(
	workspace: Wire<AdminWorkspaceView>,
	changes: Partial<Wire<ServerWorkspaceFlow>>,
): Wire<ServerWorkspaceFlow> {
	return {
		workspaceId: workspace.id,
		reviewModelAssigned: true,
		name: workspace.displayName,
		hours: [],
		days: [],
		stages: [],
		holds: [],
		longest: [],
		...changes,
	};
}

const LIST_FAILURE = {
	403: "Only instance administrators can list workspaces.",
	503: "The workspace directory is temporarily unavailable.",
} as const;

/**
 * Serves the instance workspace list. Each GET answers with the status the test last chose, after
 * any hold, and is counted when its answer is sent.
 */
function serveWorkspaces(rows: Wire<AdminWorkspaceView>[]) {
	const served = {
		rows,
		operations,
		status: 200 as 200 | 403 | 503,
		hold: undefined as Promise<void> | undefined,
		answered: 0,
	};
	server.use(
		http.get("*/admin/overview/operations", () => HttpResponse.json(served.operations)),
		http.get("*/admin/workspaces/health", () =>
			HttpResponse.json({
				refusedWorkspaceIds: [],
				unchosenBudgetWorkspaceIds: [],
				workspaces: [],
			}),
		),
		http.get("*/admin/llm/usage", () => HttpResponse.json(adminUsageReport("2026-11", []))),
		http.get("*/admin/workspaces/:id", ({ params }) => {
			const workspace = served.rows.find((row) => row.id === Number(params.id));
			return workspace === undefined
				? HttpResponse.json({ status: 404 }, { status: 404 })
				: HttpResponse.json({ ...orbitDetails, workspace });
		}),
		http.get("*/admin/workspaces/:id/usage", ({ request }) =>
			HttpResponse.json(usageReport(new URL(request.url).searchParams.get("month") ?? undefined)),
		),
		http.get("*/admin/config-audit", () => HttpResponse.json({ content: [] })),
		http.get("*/admin/config-audit/count", () => HttpResponse.json({ total: 0 })),

		http.get("*/admin/workspaces", async () => {
			await served.hold;
			served.answered += 1;
			const { status } = served;
			return status === 200
				? HttpResponse.json(served.rows)
				: HttpResponse.json(
						{ status, title: "Workspace list failed", detail: LIST_FAILURE[status] },
						{ status },
					);
		}),
	);
	return served;
}

/** Reads the list again through its own key and waits until that read has settled. */
async function rereadWorkspaces(queryClient: QueryClient) {
	await act(async () => {
		await queryClient.invalidateQueries({ queryKey: adminListWorkspacesQueryKey() });
	});
}

const administration = (name: string) => ({ name: `Open administration of ${name}` });

const ownerlessDesignLab: Wire<AdminWorkspaceView> = {
	...designLab,
	ownerLogin: undefined,
	hasOwner: false,
};

function member(
	id: string,
	displayName: string,
	{
		role = "MEMBER",
		status = "ACTIVE",
		leftAt = null,
	}: {
		role?: WorkspaceMembership["role"];
		status?: WorkspaceMembership["account"]["status"];
		leftAt?: string | null;
	} = {},
): Wire<WorkspaceMembership> {
	return {
		account: { id, status, displayName, identities: [] },
		role,
		roleSource: "PERSON",
		joinedAt: "2026-05-02T09:00:00Z",
		hidden: false,
		eligibleForPracticeReview: true,
		inReviewScope: true,
		leftAt,
		publicActivityAnswered: null,
	};
}

function serveMembers(members: Wire<WorkspaceMembership>[]) {
	const read = { active: [] as (string | null)[] };
	server.use(
		http.get("*/workspaces/design-lab/members", ({ request }) => {
			const query = new URL(request.url).searchParams;
			read.active.push(query.get("active"));
			const matching = members
				.filter(
					(row) =>
						query.get("active") !== "true" ||
						(row.leftAt === null && row.account.status === "ACTIVE"),
				)
				.sort((a, b) => (a.account.displayName ?? "").localeCompare(b.account.displayName ?? ""));
			const page = Number(query.get("page") ?? 0);
			const size = Number(query.get("size") ?? 50);
			return HttpResponse.json({
				content: matching.slice(page * size, (page + 1) * size),
				page,
				size,
				totalElements: matching.length,
				totalPages: Math.ceil(matching.length / size),
			} satisfies Wire<OffsetPageDtoWorkspaceMembership>);
		}),
	);
	return read;
}

describe("instance workspaces route", () => {
	it("shows provider cleanup without GitHub sections when the App is unavailable", async () => {
		let githubCalls = 0;
		server.use(
			http.get("*/workspaces/providers", () =>
				HttpResponse.json({
					creationPolicy: "ADMIN_ONLY",
					available: [{ kind: "GITLAB", setupUrl: "https://gitlab.example" }],
				}),
			),
			http.get("*/admin/provider-resource-cleanup", () =>
				HttpResponse.json({ content: [], page: 0, size: 25, totalElements: 0, totalPages: 0 }),
			),
			http.get("*/admin/github-installations", () => {
				githubCalls += 1;
				return HttpResponse.json([]);
			}),
			http.get("*/admin/failed-events", () => {
				githubCalls += 1;
				return HttpResponse.json({ content: [] });
			}),
		);
		renderRouteAt("/admin/workspaces/access");
		await screen.findByText("No resources pending cleanup", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("GitHub installations")).toBeNull();
		expect(screen.queryByText("Failed events")).toBeNull();
		expect(githubCalls).toBe(0);
		cleanup();
	});

	it("keeps the listed workspaces and their actions through a failed refresh, then retries", async () => {
		const served = serveWorkspaces([aet, fixtureWorkshop]);
		const queryClient = renderRouteAt("/admin/workspaces");
		await screen.findByRole("link", administration("AET"), ROUTE_RENDER_WAIT);
		const answeredBefore = served.answered;

		served.status = 503;
		await rereadWorkspaces(queryClient);
		expect(served.answered).toBe(answeredBefore + 1);
		await screen.findByText("These workspaces may be out of date");
		expect(screen.queryByText(/^Couldn’t load workspaces/u)).toBeNull();
		screen.getByRole("link", administration("AET"));
		screen.getByRole("link", administration("Fixture Workshop"));

		const retry = deferred();
		served.hold = retry.promise;
		const user = userEvent.setup();
		try {
			await user.click(screen.getByRole("button", { name: "Retry" }));
			const retrying = await screen.findByRole("button", { name: "Retrying…" });
			expect(retrying.getAttribute("aria-disabled")).toBe("true");
			screen.getByRole("link", administration("AET"));
			expect(served.answered).toBe(answeredBefore + 1);

			served.status = 200;
			served.rows = [{ ...aet, memberCount: 43 }, fixtureWorkshop, designLab];
			retry.resolve();
			await screen.findByRole("link", administration("Design Lab"));
			expect(served.answered).toBe(answeredBefore + 2);
			expect(screen.queryByText("These workspaces may be out of date")).toBeNull();
			screen.getByText("43");
		} finally {
			retry.resolve();
		}

		await user.type(screen.getByRole("searchbox", { name: "Search workspaces" }), "workshop");
		await waitFor(() => expect(screen.queryByRole("link", administration("AET"))).toBeNull());
		expect(screen.queryByRole("link", administration("Design Lab"))).toBeNull();
		screen.getByRole("link", administration("Fixture Workshop"));
		await user.keyboard("{Escape}");
		await screen.findByRole("link", administration("AET"));
		expect(document.activeElement).toBe(
			screen.getByRole("searchbox", { name: "Search workspaces" }),
		);
	});

	it("takes refused workspaces away and lists only what a later authorized read returns", async () => {
		const served = serveWorkspaces([aet]);
		const queryClient = renderRouteAt("/admin/workspaces");
		await screen.findByRole("link", administration("AET"), ROUTE_RENDER_WAIT);
		const answeredBefore = served.answered;

		served.status = 403;
		await rereadWorkspaces(queryClient);
		expect(served.answered).toBe(answeredBefore + 1);
		await waitFor(() => expect(screen.queryByRole("link", administration("AET"))).toBeNull());
		await screen.findByText("You do not have access to workspaces");
		expect(screen.queryByText("AET")).toBeNull();
		expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();

		served.status = 503;
		await rereadWorkspaces(queryClient);
		await screen.findByText("Couldn’t load workspaces");
		expect(screen.queryByText("AET")).toBeNull();
		expect(screen.queryByText("These workspaces may be out of date")).toBeNull();

		served.status = 200;
		served.rows = [designLab];
		await userEvent.setup().click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByRole("link", administration("Design Lab"));
		expect(served.answered).toBe(answeredBefore + 3);
		expect(screen.queryByText("AET")).toBeNull();
		expect(screen.queryByText("Couldn’t load workspaces")).toBeNull();

		// A first read that is refused says so, and lists nothing to retry or reach.
		cleanup();
		served.status = 403;
		renderRouteAt("/admin/workspaces");
		await screen.findByText("You do not have access to workspaces", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
		expect(screen.queryByText("No workspaces yet")).toBeNull();
		expect(screen.queryByRole("link", administration("Design Lab"))).toBeNull();
	});

	it("shows exactly the workspaces with a refused connection", async () => {
		serveWorkspaces([aet, fixtureWorkshop, designLab]);
		server.use(
			http.get("*/admin/workspaces/health", () =>
				HttpResponse.json({
					refusedWorkspaceIds: [1, 3],
					unchosenBudgetWorkspaceIds: [],
					workspaces: [
						{ workspaceId: 1, integrations: [] },
						{ workspaceId: 2, integrations: [] },
						{ workspaceId: 3, integrations: [] },
					],
				} satisfies AdminWorkspaceHealth),
			),
		);
		renderRouteAt("/admin/workspaces?health=refused");
		await screen.findByRole("link", { name: "AET" });
		expect(screen.getByRole("link", { name: "Design Lab" }).getAttribute("href")).toBe(
			"/admin/workspaces/3",
		);
		expect(screen.queryByRole("link", { name: "Fixture Workshop" })).toBeNull();
	});

	it("compares the last 30 UTC days and measures failures among outcomes, independently of requests", async () => {
		const served = serveWorkspaces([{ ...aet, memberCount: 2 }]);
		const first = {
			start: "2026-11-01T00:00:00Z",
			requested: 2,
			completed: 1,
			failed: 1,
			confirmedUsd: 0,
			calls: 0,
			unmeasured: 0,
		};
		served.operations = {
			...operations,
			workspaces: [
				workspaceFlow(aet, {
					lastRequestAt: "2026-11-30T11:00:00Z",
					days: [
						{ ...first, start: "2026-10-31T00:00:00Z" },
						first,
						{ ...first, start: "2026-11-30T00:00:00Z", requested: 5, completed: 2, failed: 0 },
					],
				}),
			],
		};
		renderRouteAt("/admin/workspaces");
		const daily = await screen.findByRole(
			"button",
			{ name: /7 review requests in 30 days for AET/u },
			ROUTE_RENDER_WAIT,
		);
		screen.getByRole("cell", { name: "2" });

		const user = userEvent.setup();
		await user.click(daily);
		await screen.findByText("25%");
		screen.getByText("1 of 4");
		const table = await screen.findByRole("table", { name: "Daily reviews" });
		expect(within(table).getAllByRole("rowheader")).toHaveLength(30);
		within(table).getByRole("row", { name: "29 Nov 0 0 0" });
		within(table).getByRole("row", { name: "1 Nov 2 1 1" });
		await user.keyboard("{Escape}");
		await waitFor(() => expect(document.activeElement).toBe(daily));
	});

	it("shows only workspaces with failures in the six hours of the server overview", async () => {
		const served = serveWorkspaces([aet, designLab]);
		const day = {
			start: "2026-11-30T00:00:00Z",
			requested: 0,
			completed: 0,
			failed: 2,
			confirmedUsd: 0,
			calls: 0,
			unmeasured: 0,
		};
		served.operations = {
			...operations,
			workspaces: [
				workspaceFlow(aet, {
					days: [day],
					hours: [
						{
							start: "2026-11-30T11:00:00Z",
							arrived: 0,
							finished: 0,
							failed: 1,
							open: 0,
							other: 0,
						},
					],
				}),
				workspaceFlow(designLab, { days: [day] }),
			],
		};
		renderRouteAt("/admin/workspaces?reviews=failed");
		await screen.findByRole("link", { name: "AET" }, ROUTE_RENDER_WAIT);
		screen.getByText("1 failed in 6 hours");
		expect(screen.queryByRole("link", { name: "Design Lab" })).toBeNull();
	});

	it("finds old and absent requests and ignores workspaces missing from the activity read", async () => {
		const served = serveWorkspaces([
			aet,
			fixtureWorkshop,
			designLab,
			{ ...aet, id: 4, displayName: "New workspace" },
		]);
		served.operations = {
			...operations,
			workspaces: [
				workspaceFlow(aet, { lastRequestAt: "2026-11-01T00:00:00Z" }),
				workspaceFlow(fixtureWorkshop, { lastRequestAt: "2026-10-31T23:59:59Z" }),
				workspaceFlow(designLab, {}),
			],
		};
		renderRouteAt("/admin/workspaces?reviews=silent");
		await screen.findByRole("link", { name: "Fixture Workshop" }, ROUTE_RENDER_WAIT);
		screen.getByRole("link", { name: "Design Lab" });
		expect(screen.queryByRole("link", { name: "AET" })).toBeNull();
		expect(screen.queryByRole("link", { name: "New workspace" })).toBeNull();
	});

	it.each([
		["model", ["AET", "Fixture Workshop"]],
		["budget", ["Design Lab"]],
		["stuck", ["AET", "Fixture Workshop", "Design Lab"]],
		["stuck&health=no-owner", ["Design Lab"]],
	] as const)("filters on recorded holds with reviews=%s", async (query, expected) => {
		const served = serveWorkspaces([aet, fixtureWorkshop, ownerlessDesignLab]);
		served.operations = {
			...operations,
			workspaces: [
				workspaceFlow(aet, { holds: [{ cause: "REVIEW_MODEL_UNBOUND", amount: 1 }] }),
				workspaceFlow(fixtureWorkshop, { holds: [{ cause: "MODEL_UNAVAILABLE", amount: 2 }] }),
				workspaceFlow(ownerlessDesignLab, { holds: [{ cause: "BUDGET_EXHAUSTED", amount: 4 }] }),
			],
		};
		renderRouteAt(`/admin/workspaces?reviews=${query}`);
		const table = await screen.findByRole(
			"table",
			{ name: "Workspaces", busy: false },
			ROUTE_RENDER_WAIT,
		);
		expect(
			within(table)
				.getAllByRole("rowheader")
				.map((cell) => within(cell).getByRole("link").textContent),
		).toStrictEqual(expected);
	});

	it("reports an unavailable activity filter and allows a retry instead of showing an empty list", async () => {
		const served = serveWorkspaces([aet]);
		served.operations = { ...operations, workspaces: [workspaceFlow(aet, {})] };
		server.use(
			http.get(
				"*/admin/overview/operations",
				() => HttpResponse.json({ status: 503 }, { status: 503 }),
				{ once: true },
			),
		);
		const queryClient = renderRouteAt("/admin/workspaces?reviews=silent");
		const retry = await screen.findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("No workspaces match your search")).toBeNull();
		await userEvent.setup().click(retry);
		await screen.findByRole("link", { name: "AET" });

		async function failRefresh(status: number) {
			server.use(
				http.get("*/admin/overview/operations", () => HttpResponse.json({ status }, { status })),
			);
			await act(async () => {
				await queryClient.invalidateQueries({ queryKey: adminGetServerOperationsQueryKey() });
			});
		}
		await failRefresh(503);
		await screen.findByText("These workspaces may be out of date");
		screen.getByRole("link", { name: "AET" });

		await failRefresh(403);
		await waitFor(() => expect(screen.queryByRole("link", { name: "AET" })).toBeNull());
		expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
	});

	it("offers to hand over the workspace only to its own sole owner", async () => {
		serveWorkspaces([aet, designLab]);
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([workspaceListItem(aet.workspaceSlug, { id: aet.id, onlyOwner: true })]),
			),
			http.get("*/workspaces/aet/members/me", () =>
				HttpResponse.json(member("21", "Workspace owner", { role: "OWNER" })),
			),
		);
		renderRouteAt("/admin/workspaces/1");
		const handOver = await screen.findByRole(
			"link",
			{ name: "Make someone else the owner" },
			ROUTE_RENDER_WAIT,
		);
		expect(handOver.getAttribute("href")).toBe("/w/aet/admin/members");
	});

	it("keeps handover out of the instance view when the operator is not its owner", async () => {
		serveWorkspaces([designLab]);
		renderRouteAt("/admin/workspaces/3");
		await screen.findByRole("heading", { name: "Design Lab" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("link", { name: "Make someone else the owner" })).toBeNull();
	});

	it("finds a missing review assignment before the first request", async () => {
		const served = serveWorkspaces([aet, designLab]);
		served.operations = {
			...operations,
			workspaces: [
				workspaceFlow(aet, {}),
				workspaceFlow(designLab, { reviewModelAssigned: false }),
			],
		};
		renderRouteAt("/admin/workspaces?reviews=unassigned");
		await screen.findByRole("link", { name: "Design Lab" }, ROUTE_RENDER_WAIT);
		screen.getByText("No review model assigned");
		expect(screen.queryByRole("link", { name: "AET" })).toBeNull();
	});

	it("finds exhausted shared budgets even when no review is waiting", async () => {
		serveWorkspaces([aet, designLab]);
		server.use(
			http.get("*/admin/llm/usage", () =>
				HttpResponse.json(
					adminUsageReport("2026-11", [
						{
							...usageReport(),
							displayName: designLab.displayName,
							events: 0,
							instanceTotalCostUsd: 0,
							workspaceSlug: designLab.workspaceSlug,
							instanceMonthlyBudgetUsd: 0,
							instanceBudgetChoice: "LIMIT",
							instanceBudgetVerdict: "EXHAUSTED",
							instancePaused: true,
						},
					]),
				),
			),
		);
		renderRouteAt("/admin/workspaces?health=limit");
		const link = await screen.findByRole("link", { name: "Budget used up" }, ROUTE_RENDER_WAIT);
		expect(link.getAttribute("href")).toBe("/admin/workspaces/3#budget");
		expect(screen.queryByRole("link", { name: "AET" })).toBeNull();
	});

	it("names an unusual run only while its workspace queue returns the same job", async () => {
		const served = serveWorkspaces([designLab]);
		const job = reviewQueueHead.runningLong;
		served.operations = {
			...operations,
			workspaces: [
				workspaceFlow(designLab, {
					stages: [
						{ stage: "REVIEW", active: 1, slow: 300, delayed: true, since: "2026-11-30T11:40:00Z" },
					],
					longest: [
						{
							delayed: true,
							kind: "ITEM",
							stage: "REVIEW",
							attempt: 3,
							since: "2026-11-30T11:40:00Z",
							requestedAt: "2026-11-30T11:38:00Z",
							queueEntry: { workspaceSlug: "design-lab", jobId: job.jobId },
						},
					],
				}),
			],
		};
		const queue: typeof busyReviewQueue = {
			...busyReviewQueue,
			head: [
				{
					...job,
					item: { ...job.item, title: "Repair the test runner", container: "studio/tools" },
				},
			],
		};
		server.use(
			http.get("*/workspaces/design-lab/practices/reviews/queue", () => HttpResponse.json(queue)),
		);
		const client = renderRouteAt("/admin/workspaces/3");
		const link = await screen.findByRole(
			"link",
			{ name: /studio\/tools.*Repair the test runner/u },
			ROUTE_RENDER_WAIT,
		);
		expect(link.getAttribute("href")).toContain("/w/design-lab/admin/practices/reviews");
		expect(link.getAttribute("href")).toContain(job.reviewId);
		queue.head = [reviewQueueHead.runningShort];
		await act(async () => {
			await client.invalidateQueries({
				queryKey: getReviewQueueQueryKey({ path: { workspaceSlug: "design-lab" } }),
			});
		});
		await waitFor(() => expect(screen.queryByText(/Repair the test runner/u)).toBeNull());
		const unusual = within(screen.getByRole("table", { name: "Longest unusual runs" }));
		expect(unusual.queryByRole("columnheader", { name: "Workspace" })).toBeNull();
		expect(unusual.queryByRole("columnheader", { name: "Confirmed cost" })).toBeNull();
		unusual.getByRole("columnheader", { name: "Usually under" });
	});

	it("changes the usage month from the workspace detail", async () => {
		serveWorkspaces([designLab]);
		const { router } = renderRouteAtWithRouter("/admin/workspaces/3?month=2026-10#usage-details");
		const previous = await screen.findByRole("link", { name: "Previous month" }, ROUTE_RENDER_WAIT);
		await userEvent.setup().click(previous);
		await waitFor(() => expect(router.state.location.search).toMatchObject({ month: "2026-09" }));
		expect(router.state.location.hash).toBe("usage-details");
	});

	it("appoints a current member with an active account as the owner, then reads the list again", async () => {
		const served = serveWorkspaces([aet, ownerlessDesignLab]);
		const read = serveMembers([
			member("21", "Grace Hopper", { role: "ADMIN" }),
			member("22", "Blocked Ben", { status: "BLOCKED" }),
			member("23", "Left Lena", { leftAt: "2026-06-01T09:00:00Z" }),
		]);
		const appointed: AppointOwnerRequest[] = [];
		server.use(
			http.post("*/workspaces/design-lab/members/owner", async ({ request }) => {
				appointed.push(zAppointOwnerRequest.parse(await request.json()));
				served.rows = [aet, { ...designLab }];
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt("/admin/workspaces/3");
		const user = userEvent.setup();
		await user.click(
			await screen.findByRole("button", { name: "Appoint owner" }, ROUTE_RENDER_WAIT),
		);
		expect(screen.queryByRole("button", { name: "Appoint owner of AET" })).toBeNull();

		await user.click(await screen.findByRole("radio", { name: /Grace Hopper/u }));
		expect(read.active).toContain("true");
		// A blocked account cannot sign in, and a member who left is no member: neither is offered.
		expect(screen.queryByRole("radio", { name: /Blocked Ben/u })).toBeNull();
		expect(screen.queryByRole("radio", { name: /Left Lena/u })).toBeNull();
		await user.click(screen.getByRole("button", { name: "Make Grace Hopper the owner" }));

		await waitFor(() => expect(appointed).toStrictEqual([{ accountId: "21" }]));
		await waitFor(() => expect(screen.queryByRole("button", { name: "Appoint owner" })).toBeNull());
		screen.getByText("grace");
	});

	it("withdraws a selected owner when the member list can no longer be verified", async () => {
		serveWorkspaces([ownerlessDesignLab]);
		serveMembers([member("21", "Grace Hopper")]);
		const queryClient = renderRouteAt("/admin/workspaces/3");
		const user = userEvent.setup();
		await user.click(
			await screen.findByRole("button", { name: "Appoint owner" }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("radio", { name: /Grace Hopper/u }));
		screen.getByRole("button", { name: "Make Grace Hopper the owner" });

		server.use(
			http.get("*/workspaces/design-lab/members", () =>
				HttpResponse.json({ status: 503, title: "Members unavailable" }, { status: 503 }),
			),
		);
		await act(async () => {
			await queryClient.invalidateQueries({
				queryKey: listMembershipsQueryKey({ path: { workspaceSlug: "design-lab" } }),
			});
		});
		await screen.findByText("Couldn’t load the members");
		expect(screen.queryByText(/Grace Hopper/u)).toBeNull();
		const confirm = within(screen.getByRole("dialog")).getByRole("button", {
			name: "Appoint owner",
		});
		expect(confirm).toHaveProperty("disabled", true);
	});

	it("offers the appointment in a closed workspace, not in one that an admin suspended", async () => {
		serveWorkspaces([
			{ ...ownerlessDesignLab, status: "SUSPENDED", closingAt: "2026-06-01T09:00:00Z" },
			{ ...aet, status: "SUSPENDED", ownerLogin: undefined, hasOwner: false },
		]);
		serveMembers([member("21", "Grace Hopper")]);
		renderRouteAt("/admin/workspaces/3");
		const user = userEvent.setup();
		await user.click(
			await screen.findByRole("button", { name: "Appoint owner" }, ROUTE_RENDER_WAIT),
		);

		await screen.findByRole("radio", { name: /Grace Hopper/u });
		expect(screen.queryByRole("button", { name: "Appoint owner of AET", hidden: true })).toBeNull();
	});

	it("offers a candidate whom a full page of members who left or never signed in sorts after", async () => {
		serveWorkspaces([ownerlessDesignLab]);
		serveMembers([
			...Array.from({ length: 13 }, (_, index) =>
				member(String(100 + index), `Aaron ${String(index).padStart(2, "0")}`, {
					leftAt: "2026-06-01T09:00:00Z",
				}),
			),
			...Array.from({ length: 12 }, (_, index) =>
				member(String(200 + index), `Abby ${String(index).padStart(2, "0")}`, {
					status: "UNCLAIMED",
				}),
			),
			member("21", "Zoe Candidate"),
		]);
		renderRouteAt("/admin/workspaces/3");
		const user = userEvent.setup();
		await user.click(
			await screen.findByRole("button", { name: "Appoint owner" }, ROUTE_RENDER_WAIT),
		);

		await screen.findByRole("radio", { name: /Zoe Candidate/u });
		expect(within(screen.getByRole("dialog")).getAllByRole("radio")).toHaveLength(1);
		expect(screen.queryByText("No member can become the owner")).toBeNull();
		expect(screen.queryByText(/not listed/u)).toBeNull();
	});

	it("says how many candidates the first page leaves out", async () => {
		serveWorkspaces([ownerlessDesignLab]);
		serveMembers(
			Array.from({ length: 23 }, (_, index) =>
				member(String(100 + index), `Member ${String(index).padStart(2, "0")}`),
			),
		);
		renderRouteAt("/admin/workspaces/3");
		const user = userEvent.setup();
		await user.click(
			await screen.findByRole("button", { name: "Appoint owner" }, ROUTE_RENDER_WAIT),
		);

		await screen.findByRole("radio", { name: /Member 00/u });
		expect(within(screen.getByRole("dialog")).getAllByRole("radio")).toHaveLength(20);
		screen.getByText(/3 more members are not listed/u);
	});

	it("reads the list again when someone else appointed an owner first", async () => {
		const served = serveWorkspaces([aet, ownerlessDesignLab]);
		serveMembers([member("21", "Grace Hopper")]);
		server.use(
			http.post("*/workspaces/design-lab/members/owner", () => {
				served.rows = [aet, { ...designLab }];
				return HttpResponse.json(
					{
						status: 409,
						title: "Workspace has an owner",
						detail: "Design Lab has an owner. Its owners decide who else becomes an owner.",
					},
					{ status: 409 },
				);
			}),
		);
		renderRouteAt("/admin/workspaces/3");
		const user = userEvent.setup();
		await user.click(
			await screen.findByRole("button", { name: "Appoint owner" }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("radio", { name: /Grace Hopper/u }));
		await user.click(screen.getByRole("button", { name: "Make Grace Hopper the owner" }));

		await screen.findByText("grace");
		await waitFor(() => expect(screen.queryByRole("button", { name: "Appoint owner" })).toBeNull());
	});
});
