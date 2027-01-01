import type { QueryClient } from "@tanstack/react-query";
import { act, cleanup, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import {
	adminListWorkspacesQueryKey,
	listMembershipsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type {
	AdminWorkspaceView,
	AppointOwnerRequest,
	SilentMode,
	OffsetPageDtoWorkspaceMembership,
	WorkspaceMembership,
} from "@/api/types.gen";
import { zAppointOwnerRequest } from "@/api/zod.gen";
import type { Wire } from "@/lib/dates";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/admin/workspaces"), ROUTE_RENDER_WAIT.timeout);

// The page is not workspace-scoped, so the reader belongs to no workspace here.
beforeEach(() => {
	server.use(http.get("*/workspaces", () => HttpResponse.json([])));
});

const aet: Wire<AdminWorkspaceView> = {
	id: 1,
	workspaceSlug: "aet",
	displayName: "AET",
	status: "ACTIVE",
	accountLogin: "aet-org",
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
	ownerLogin: "grace",
	memberCount: 5,
	hasOwner: true,
	createdAt: "2026-05-01T00:00:00Z",
};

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
		status: 200 as 200 | 403 | 503,
		hold: undefined as Promise<void> | undefined,
		answered: 0,
	};
	server.use(
		// The admin layout reads the instance settings; a healthy answer keeps its own alert away.
		http.get("*/admin/settings/silent-mode", () =>
			HttpResponse.json({ etag: "1", engaged: false } satisfies SilentMode),
		),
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
	};
}

/**
 * Serves Design Lab's member list as the server does: sorted by name, narrowed to current members
 * with an active account when the request asks for them, and paged. Records each `active` value.
 */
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
	it("keeps the listed workspaces and their actions through a failed refresh, then retries", async () => {
		const served = serveWorkspaces([aet, fixtureWorkshop]);
		const queryClient = renderRouteAt("/admin/workspaces");
		await screen.findByRole("link", administration("AET"), ROUTE_RENDER_WAIT);
		const answeredBefore = served.answered;

		served.status = 503;
		await rereadWorkspaces(queryClient);
		expect(served.answered).toBe(answeredBefore + 1);
		await screen.findByText("These workspaces may be out of date");
		expect(screen.queryByText(/^We could not load workspaces/u)).toBeNull();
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
		await screen.findByText("We could not load workspaces");
		expect(screen.queryByText("AET")).toBeNull();
		expect(screen.queryByText("These workspaces may be out of date")).toBeNull();

		served.status = 200;
		served.rows = [designLab];
		await userEvent.setup().click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByRole("link", administration("Design Lab"));
		expect(served.answered).toBe(answeredBefore + 3);
		expect(screen.queryByText("AET")).toBeNull();
		expect(screen.queryByText("We could not load workspaces")).toBeNull();

		// A first read that is refused says so, and lists nothing to retry or reach.
		cleanup();
		served.status = 403;
		renderRouteAt("/admin/workspaces");
		await screen.findByText("You do not have access to workspaces", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
		expect(screen.queryByText("No workspaces yet")).toBeNull();
		expect(screen.queryByRole("link", administration("Design Lab"))).toBeNull();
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
		renderRouteAt("/admin/workspaces");
		const user = userEvent.setup();
		await user.click(
			await screen.findByRole("button", { name: "Appoint owner of Design Lab" }, ROUTE_RENDER_WAIT),
		);
		expect(screen.queryByRole("button", { name: "Appoint owner of AET" })).toBeNull();

		await user.click(await screen.findByRole("radio", { name: /Grace Hopper/u }));
		expect(read.active).toContain("true");
		// A blocked account cannot sign in, and a member who left is no member: neither is offered.
		expect(screen.queryByRole("radio", { name: /Blocked Ben/u })).toBeNull();
		expect(screen.queryByRole("radio", { name: /Left Lena/u })).toBeNull();
		await user.click(screen.getByRole("button", { name: "Make Grace Hopper the owner" }));

		await waitFor(() => expect(appointed).toStrictEqual([{ accountId: "21" }]));
		await waitFor(() =>
			expect(screen.queryByRole("button", { name: "Appoint owner of Design Lab" })).toBeNull(),
		);
		screen.getByText("grace");
	});

	it("withdraws a selected owner when the member list can no longer be verified", async () => {
		serveWorkspaces([ownerlessDesignLab]);
		serveMembers([member("21", "Grace Hopper")]);
		const queryClient = renderRouteAt("/admin/workspaces");
		const user = userEvent.setup();
		await user.click(
			await screen.findByRole("button", { name: "Appoint owner of Design Lab" }, ROUTE_RENDER_WAIT),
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
		await screen.findByText("We could not load the members");
		expect(screen.queryByText(/Grace Hopper/u)).toBeNull();
		expect(screen.getByRole("button", { name: "Appoint owner" }).hasAttribute("disabled")).toBe(
			true,
		);
	});

	it("offers the appointment in a closed workspace, not in one that an admin suspended", async () => {
		serveWorkspaces([
			{ ...ownerlessDesignLab, status: "SUSPENDED", closingAt: "2026-06-01T09:00:00Z" },
			{ ...aet, status: "SUSPENDED", ownerLogin: undefined, hasOwner: false },
		]);
		const read = serveMembers([member("21", "Grace Hopper")]);
		renderRouteAt("/admin/workspaces");
		const user = userEvent.setup();
		await user.click(
			await screen.findByRole("button", { name: "Appoint owner of Design Lab" }, ROUTE_RENDER_WAIT),
		);

		await screen.findByRole("radio", { name: /Grace Hopper/u });
		expect(read.active).toContain("true");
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
		renderRouteAt("/admin/workspaces");
		const user = userEvent.setup();
		await user.click(
			await screen.findByRole("button", { name: "Appoint owner of Design Lab" }, ROUTE_RENDER_WAIT),
		);

		await screen.findByRole("radio", { name: /Zoe Candidate/u });
		expect(screen.getAllByRole("radio")).toHaveLength(1);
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
		renderRouteAt("/admin/workspaces");
		const user = userEvent.setup();
		await user.click(
			await screen.findByRole("button", { name: "Appoint owner of Design Lab" }, ROUTE_RENDER_WAIT),
		);

		await screen.findByRole("radio", { name: /Member 00/u });
		expect(screen.getAllByRole("radio")).toHaveLength(20);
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
		renderRouteAt("/admin/workspaces");
		const user = userEvent.setup();
		await user.click(
			await screen.findByRole("button", { name: "Appoint owner of Design Lab" }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("radio", { name: /Grace Hopper/u }));
		await user.click(screen.getByRole("button", { name: "Make Grace Hopper the owner" }));

		await screen.findByText(/Design Lab has an owner/u);
		await waitFor(() =>
			expect(screen.queryByRole("button", { name: "Appoint owner of Design Lab" })).toBeNull(),
		);
	});
});

it("shows the emergency access history for the selected workspace", async () => {
	const user = userEvent.setup();
	serveWorkspaces([aet, designLab]);
	server.use(
		http.get("*/admin/workspaces/3/emergency-access", () =>
			HttpResponse.json([
				{
					id: 1,
					workspaceId: 3,
					actorId: 7,
					reason: "Restore the team owner",
					startedAt: "2027-01-01T10:00:00Z",
					expiresAt: "2027-01-01T11:00:00Z",
				},
			]),
		),
	);
	renderRouteAt("/admin/workspaces");
	await user.click(await screen.findByRole("combobox", { name: "Workspace" }, ROUTE_RENDER_WAIT));
	await user.click(await screen.findByRole("option", { name: /Design Lab/ }));
	expect(await screen.findByText("Restore the team owner")).toBeTruthy();
	expect(screen.getByText("Instance administrator #7")).toBeTruthy();
});
