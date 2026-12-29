import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, describe, expect, it, onTestFinished } from "vitest";
import { exampleWireReference } from "@/stories/integrations/test-data";

import type {
	AssignRoleRequest,
	SetMemberHiddenRequest,
	WorkspaceMembership,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { problemType } from "@/lib/problem-detail";
import { currentUser } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { QUERY_STALE_TIME_MS } from "@/runtime/tanstack-query/query-defaults";
import { deferred } from "@/test/async";
import { expectPendingRetry } from "@/test/read-retry";
import {
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
	loadRouteCode,
	testQueryClient,
} from "@/test/router-harness";

beforeAll(
	async () => loadRouteCode("/w/acme/admin/members", "/w/acme/admin/settings"),
	ROUTE_RENDER_WAIT.timeout,
);

const WORKSPACE = workspaceListItem("acme", { displayName: "Acme", practicesEnabled: true });
const TUTORS = workspaceListItem("tutors", {
	id: 2,
	displayName: "Tutors",
	practicesEnabled: true,
});

function member(
	accountId: string,
	account: Partial<Wire<WorkspaceMembership>["account"]>,
	overrides: Partial<Wire<WorkspaceMembership>> = {},
): Wire<WorkspaceMembership> {
	return {
		account: {
			id: accountId,
			status: "ACTIVE",
			identities: [],
			...account,
		},
		role: "MEMBER",
		joinedAt: "2026-03-02T09:00:00Z",
		leftAt: null,
		hidden: false,
		inReviewScope: true,
		eligibleForPracticeReview: true,
		roleSource: "PROVIDER",
		publicActivity: null,
		...overrides,
	};
}

const ADA = member("7", {
	displayName: "Ada Lovelace",
	identities: [
		{
			reference: exampleWireReference({
				provider: "GITHUB",
				kind: "identity",
				id: "ada",
				nativeLabel: "ada",
				title: "Ada Lovelace",
			}),
		},
		{
			reference: exampleWireReference({
				provider: "GITLAB",
				kind: "identity",
				id: "ada-lrz",
				nativeLabel: "ada-lrz",
				title: "Ada (LRZ)",
			}),
		},
	],
});

const SAM = member("8", {
	status: "UNCLAIMED",
	identities: [
		{
			reference: exampleWireReference({
				provider: "GITHUB",
				kind: "identity",
				id: "sam",
				nativeLabel: "sam",
				title: "Sam Unclaimed",
			}),
		},
	],
});

function membershipPage(
	content: Wire<WorkspaceMembership>[],
	number = 0,
	totalElements = content.length,
	size = 10,
) {
	return {
		content,
		page: number,
		size,
		totalElements,
		totalPages: Math.ceil(totalElements / size),
	};
}

function mockMembersRoute(members: Wire<WorkspaceMembership>[] = [ADA, SAM]) {
	server.use(
		http.get("*/workspaces/:workspaceSlug/members/join-link", () =>
			HttpResponse.json({ available: false }),
		),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces", () => HttpResponse.json([WORKSPACE])),
		http.get("*/workspaces/:workspaceSlug", () =>
			HttpResponse.json({ ...WORKSPACE, hasRoster: true }),
		),
		http.get("*/workspaces/:workspaceSlug/connections/catalog", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/members", () =>
			HttpResponse.json(membershipPage(members)),
		),
		http.get("*/workspaces/:workspaceSlug/teams", () => HttpResponse.json([])),
	);
}

const REVIEWERS = {
	id: 3,
	reference: exampleWireReference({
		provider: "GITHUB",
		kind: "team",
		id: "3",
		title: "Reviewers",
	}),
	slug: "reviewers",
	hidden: false,
	membershipCount: 1,
	repoPermissionCount: 0,
	repositories: [],
	labels: [],
	members: [],
};

/**
 * The members read: Ada and Sam at once, until a read names `param`. That read waits for `held`,
 * then answers Sam alone. Every read's search params land in `requests`.
 */
function holdMembersReadNaming(
	param: "q" | "team",
	held: Promise<void>,
	requests: Record<string, string>[] = [],
) {
	return http.get("*/workspaces/:workspaceSlug/members", async ({ request }) => {
		const params = new URL(request.url).searchParams;
		requests.push(Object.fromEntries(params));
		if (params.get(param) === null) {
			return HttpResponse.json(membershipPage([ADA, SAM]));
		}
		await held;
		return HttpResponse.json(membershipPage([SAM]));
	});
}

function membersTable(): HTMLElement {
	return screen.getByRole("table", { name: "Workspace members" });
}

function rowOf(name: string): HTMLElement {
	const row = screen.getByText(name, { selector: "div" }).closest("tr");
	if (row === null) {
		throw new Error(`No row for ${name}`);
	}
	return row;
}

describe("workspace members route", () => {
	it("does not trap sidebar navigation", async () => {
		mockMembersRoute();
		const { router } = renderRouteAtWithRouter("/w/acme/admin/members");

		await screen.findByRole("heading", { name: "People" }, ROUTE_RENDER_WAIT);
		fireEvent.click(await screen.findByRole("link", { name: "Settings" }));

		await waitFor(() => expect(router.state.location.pathname).toBe("/w/acme/admin/settings"));
	});

	it("shows one row per account, with every identity and unclaimed accounts marked", async () => {
		mockMembersRoute();
		renderRouteAt("/w/acme/admin/members");

		await screen.findByText("Ada Lovelace", { selector: "div" }, ROUTE_RENDER_WAIT);
		const ada = within(rowOf("Ada Lovelace"));
		ada.getByText("ada");
		ada.getByText("ada-lrz");
		screen.getByText("Showing 2 of 2 members");

		const sam = within(rowOf("Sam Unclaimed"));
		sam.getByText("Unclaimed");
		expect(sam.queryByText("Active")).toBeNull();
	});

	it("shows Review scope from the server's in-scope fact", async () => {
		mockMembersRoute([ADA, { ...SAM, inReviewScope: false }]);
		renderRouteAt("/w/acme/admin/members");

		await screen.findByText("Ada Lovelace", { selector: "div" }, ROUTE_RENDER_WAIT);
		within(rowOf("Ada Lovelace")).getByText("Included");
		within(rowOf("Sam Unclaimed")).getByText("Excluded");
	});

	it("reads only the selected page and uses the server count before an explicit page jump", async () => {
		const many = Array.from({ length: 10 }, (_, index) =>
			member(String(index + 100), { displayName: `Member ${String(index).padStart(3, "0")}` }),
		);
		const requests: Record<string, string>[] = [];
		const pages: number[] = [];
		mockMembersRoute();
		server.use(
			http.get("*/workspaces/:workspaceSlug/members", ({ request }) => {
				const params = new URL(request.url).searchParams;
				const page = Number(params.get("page"));
				pages.push(page);
				requests.push(Object.fromEntries(params));
				return HttpResponse.json(membershipPage(many, 0, 21));
			}),
		);
		renderRouteAt("/w/acme/admin/members");
		await screen.findByText("Showing 10 of 21 members", undefined, ROUTE_RENDER_WAIT);
		expect(pages).toStrictEqual([0]);
		expect(requests).toStrictEqual([{ page: "0", size: "10", sort: "name,asc" }]);
		expect(screen.queryByText("Sam Unclaimed", { selector: "div" })).toBeNull();
		server.use(
			http.get("*/workspaces/:workspaceSlug/members", ({ request }) => {
				pages.push(Number(new URL(request.url).searchParams.get("page")));
				return HttpResponse.json(membershipPage([SAM], 2, 21));
			}),
		);
		const pageLink = screen.getByRole("link", { name: "Go to page 3" });
		const prevented: boolean[] = [];
		const recordDefault = (event: MouseEvent) => {
			prevented.push(event.defaultPrevented);
			// Suppress the browser's default after the router has handled the event.
			event.preventDefault();
		};
		document.addEventListener("click", recordDefault);
		try {
			fireEvent.click(pageLink, { ctrlKey: true });
			fireEvent.click(pageLink, { metaKey: true });
		} finally {
			document.removeEventListener("click", recordDefault);
		}
		expect(prevented).toStrictEqual([false, false]);
		expect(pages).toStrictEqual([0]);

		await userEvent.click(pageLink);
		await screen.findByText("Sam Unclaimed", { selector: "div" }, ROUTE_RENDER_WAIT);
		screen.getByText("Showing 1 of 21 members");
		expect(pages).toStrictEqual([0, 2]);
		const current = screen.getAllByRole("link", { current: "page", name: /^Go to /u });
		expect(current).toStrictEqual([pageLink]);
	});

	it("opens a later page directly without reading earlier pages", async () => {
		const requests: Record<string, string>[] = [];
		mockMembersRoute();
		server.use(
			http.get("*/workspaces/:workspaceSlug/members", ({ request }) => {
				requests.push(Object.fromEntries(new URL(request.url).searchParams));
				return HttpResponse.json(membershipPage([SAM], 2, 21));
			}),
		);
		renderRouteAt("/w/acme/admin/members?page=2");
		await screen.findByText("Sam Unclaimed", { selector: "div" }, ROUTE_RENDER_WAIT);
		screen.getByText("Showing 1 of 21 members");
		expect(screen.queryByText("Ada Lovelace", { selector: "div" })).toBeNull();
		expect(requests).toStrictEqual([{ page: "2", size: "10", sort: "name,asc" }]);
	});

	it("keeps focus on Next when the last page loads and only marks the page number current", async () => {
		mockMembersRoute();
		server.use(
			http.get("*/workspaces/:workspaceSlug/members", ({ request }) => {
				const index = Number(new URL(request.url).searchParams.get("page"));
				return HttpResponse.json(membershipPage([ADA, SAM].slice(index - 1, index), index, 21));
			}),
		);
		renderRouteAt("/w/acme/admin/members?page=1");
		const next = await screen.findByRole("link", { name: "Go to next page" }, ROUTE_RENDER_WAIT);
		expect(screen.getAllByRole("link", { name: /^Go to /u, current: "page" })).toStrictEqual([
			screen.getByRole("link", { name: "Go to page 2" }),
		]);
		await userEvent.click(next);
		await screen.findByText("Sam Unclaimed", { selector: "div" }, ROUTE_RENDER_WAIT);
		expect(document.activeElement).toBe(next);
		expect(next.hasAttribute("href")).toBe(false);
		expect(next.getAttribute("aria-disabled")).toBe("true");
	});

	it("keeps an empty page honest and lets the reader return to the first page", async () => {
		const pages: number[] = [];
		mockMembersRoute();
		server.use(
			http.get("*/workspaces/:workspaceSlug/members", ({ request }) => {
				const page = Number(new URL(request.url).searchParams.get("page"));
				pages.push(page);
				return HttpResponse.json(membershipPage([], 9, 2));
			}),
		);
		renderRouteAt("/w/acme/admin/members?page=9");
		await screen.findByText("No members on this page", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("This workspace has no members yet.")).toBeNull();
		expect(pages).toStrictEqual([9]);
		server.use(
			http.get("*/workspaces/:workspaceSlug/members", ({ request }) => {
				pages.push(Number(new URL(request.url).searchParams.get("page")));
				return HttpResponse.json(membershipPage([ADA, SAM]));
			}),
		);
		await userEvent.click(screen.getByRole("button", { name: "Go to first page" }));
		await screen.findByText("Ada Lovelace", { selector: "div" }, ROUTE_RENDER_WAIT);
		expect(pages).toStrictEqual([9, 0]);
	});

	it.each(["Profile", "123"])(
		"sends search %s, team, sorting and page scope without filtering the server's result again",
		async (query) => {
			const profileMatch = {
				...ADA,
				account: {
					...ADA.account,
					identities: [
						{
							reference: exampleWireReference({
								provider: "GITHUB",
								kind: "identity",
								id: "ada",
								nativeLabel: "ada",
								title: `${query} match`,
							}),
						},
					],
				},
			};
			const requests: Record<string, string>[] = [];
			mockMembersRoute();
			server.use(
				http.get("*/workspaces/:workspaceSlug/teams", () => HttpResponse.json([REVIEWERS])),
				http.get("*/workspaces/:workspaceSlug/members", ({ request }) => {
					const params = new URL(request.url).searchParams;
					requests.push(Object.fromEntries(params));
					return HttpResponse.json(membershipPage([profileMatch], 1, 21, 20));
				}),
			);
			renderRouteAt(
				`/w/acme/admin/members?q=${query}&team=3&sort=username&desc=true&page=1&size=20`,
			);
			await screen.findByText("Ada Lovelace", { selector: "div" }, ROUTE_RENDER_WAIT);
			screen.getByText("Showing 1 of 21 members");
			expect(requests).toStrictEqual([
				{ q: query, team: "3", sort: "username,desc", page: "1", size: "20" },
			]);
			expect(screen.getByRole("columnheader", { name: "Username" }).getAttribute("aria-sort")).toBe(
				"descending",
			);
		},
	);

	it("preserves the server's username order and reverses the sort through the URL", async () => {
		const ada = {
			...ADA,
			account: {
				...ADA.account,
				identities: [
					{
						reference: exampleWireReference({
							provider: "GITHUB",
							kind: "identity",
							id: "zzz",
							nativeLabel: "zzz",
						}),
					},
				],
			},
		};
		const sam = {
			...SAM,
			account: {
				...SAM.account,
				identities: [
					{
						reference: exampleWireReference({
							provider: "GITHUB",
							kind: "identity",
							id: "aaa",
							nativeLabel: "aaa",
							title: "Sam Unclaimed",
						}),
					},
				],
			},
		};
		const sorts: (string | null)[] = [];
		mockMembersRoute();
		server.use(
			http.get("*/workspaces/:workspaceSlug/members", ({ request }) => {
				const sort = new URL(request.url).searchParams.get("sort");
				sorts.push(sort);
				return HttpResponse.json(membershipPage([ada, sam]));
			}),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/admin/members");
		await screen.findByText("Ada Lovelace", { selector: "div" }, ROUTE_RENDER_WAIT);
		server.use(
			http.get("*/workspaces/:workspaceSlug/members", ({ request }) => {
				sorts.push(new URL(request.url).searchParams.get("sort"));
				return HttpResponse.json(membershipPage([sam, ada]));
			}),
		);
		await userEvent.click(screen.getByRole("button", { name: "Username" }));
		await waitFor(() => expect(sorts).toContain("username,asc"), ROUTE_RENDER_WAIT);
		await waitFor(() =>
			expect(
				within(screen.getByRole("table", { name: "Workspace members" })).getAllByRole("row")[1],
			).toBe(rowOf("Sam Unclaimed")),
		);
		server.use(
			http.get("*/workspaces/:workspaceSlug/members", ({ request }) => {
				sorts.push(new URL(request.url).searchParams.get("sort"));
				return HttpResponse.json(membershipPage([ada, sam]));
			}),
		);
		await userEvent.click(screen.getByRole("button", { name: "Username" }));
		await waitFor(() => expect(sorts).toContain("username,desc"), ROUTE_RENDER_WAIT);
		await waitFor(() =>
			expect(
				within(screen.getByRole("table", { name: "Workspace members" })).getAllByRole("row")[1],
			).toBe(rowOf("Ada Lovelace")),
		);
		expect(router.state.location.search).toStrictEqual(
			expect.objectContaining({ sort: "username", desc: true }),
		);
	});

	it.each([
		{ scope: "every team", url: "/w/acme/admin/members", team: undefined },
		{ scope: "one team", url: "/w/acme/admin/members?team=3", team: "3" },
	])(
		"keeps the members of $scope on screen while a new search loads, then shows its result",
		async ({ url, team }) => {
			const searched = deferred();
			const requests: Record<string, string>[] = [];
			mockMembersRoute();
			server.use(
				http.get("*/workspaces/:workspaceSlug/teams", () => HttpResponse.json([REVIEWERS])),
				holdMembersReadNaming("q", searched.promise, requests),
			);
			// A failed assertion must still answer the held search, or cleanup waits on it.
			try {
				renderRouteAt(url);
				await screen.findByText("Showing 2 of 2 members", undefined, ROUTE_RENDER_WAIT);

				const search = screen.getByRole("searchbox", { name: "Search members" });
				fireEvent.change(search, {
					target: { value: "sam" },
				});
				await waitFor(() => expect(requests.some((request) => request.q === "sam")).toBe(true));

				// Same workspace and team: the rows already read stay, marked busy, until the search answers.
				expect(membersTable().getAttribute("aria-busy")).toBe("true");
				within(membersTable()).getByText("Ada Lovelace", { selector: "div" });
				within(membersTable()).getByText("Sam Unclaimed", { selector: "div" });

				searched.resolve();
				await screen.findByText("Showing 1 of 1 member", undefined, ROUTE_RENDER_WAIT);
				expect(screen.queryByText("Ada Lovelace", { selector: "div" })).toBeNull();
				expect(membersTable().getAttribute("aria-busy")).toBeNull();
				fireEvent.click(screen.getByRole("button", { name: "Clear search" }));
				await screen.findByText("Showing 2 of 2 members", undefined, ROUTE_RENDER_WAIT);
				expect(document.activeElement).toBe(search);
				expect(requests.every((request) => request.team === team)).toBe(true);
			} finally {
				searched.resolve();
			}
		},
	);

	it("never shows another team's members while the chosen team loads", async () => {
		const reviewers = deferred();
		mockMembersRoute();
		server.use(
			http.get("*/workspaces/:workspaceSlug/teams", () => HttpResponse.json([REVIEWERS])),
			holdMembersReadNaming("team", reviewers.promise),
		);
		try {
			renderRouteAt("/w/acme/admin/members");
			await screen.findByText("Showing 2 of 2 members", undefined, ROUTE_RENDER_WAIT);
			const user = userEvent.setup();

			await user.click(screen.getByRole("combobox", { name: "Filter members by team" }));
			await user.click(await screen.findByRole("option", { name: /Reviewers/u }));

			await waitFor(() =>
				expect(screen.queryByText("Ada Lovelace", { selector: "div" })).toBeNull(),
			);
			expect(screen.queryByText("Sam Unclaimed", { selector: "div" })).toBeNull();
			expect(screen.queryByText("Showing 2 of 2 members")).toBeNull();
			expect(membersTable().getAttribute("aria-busy")).toBe("true");

			reviewers.resolve();
			await screen.findByText("Sam Unclaimed", { selector: "div" }, ROUTE_RENDER_WAIT);
			screen.getByText("Showing 1 of 1 member");
		} finally {
			reviewers.resolve();
		}
	});

	it("never shows one workspace's members while another workspace's load", async () => {
		const tutorsMembers = deferred();
		mockMembersRoute([ADA]);
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([WORKSPACE, TUTORS])),
			http.get("*/workspaces/tutors", () => HttpResponse.json(TUTORS)),
			http.get("*/workspaces/tutors/members", async () => {
				await tutorsMembers.promise;
				return HttpResponse.json(membershipPage([SAM]));
			}),
		);
		try {
			const { router } = renderRouteAtWithRouter("/w/acme/admin/members");
			await screen.findByText("Ada Lovelace", { selector: "div" }, ROUTE_RENDER_WAIT);

			await router.navigate({
				to: "/w/$workspaceSlug/admin/members",
				params: { workspaceSlug: "tutors" },
			});

			await waitFor(() =>
				expect(screen.queryByText("Ada Lovelace", { selector: "div" })).toBeNull(),
			);
			expect(membersTable().getAttribute("aria-busy")).toBe("true");

			tutorsMembers.resolve();
			await screen.findByText("Sam Unclaimed", { selector: "div" }, ROUTE_RENDER_WAIT);
			expect(screen.queryByText("Ada Lovelace", { selector: "div" })).toBeNull();
		} finally {
			tutorsMembers.resolve();
		}
	});

	it("hides a member by account id", async () => {
		let hidden: { accountId: unknown; body: SetMemberHiddenRequest } | undefined;
		mockMembersRoute();
		server.use(
			http.patch<{ accountId: string }, SetMemberHiddenRequest>(
				"*/workspaces/:workspaceSlug/members/:accountId/hidden",
				async ({ params, request }) => {
					hidden = { accountId: params.accountId, body: await request.json() };
					return HttpResponse.json({ ...SAM, hidden: true });
				},
			),
		);
		renderRouteAt("/w/acme/admin/members");

		fireEvent.click(
			await screen.findByRole(
				"button",
				{ name: "Hide Sam Unclaimed from workspace activity" },
				ROUTE_RENDER_WAIT,
			),
		);

		await waitFor(() => expect(hidden).toStrictEqual({ accountId: "8", body: { hidden: true } }));
	});

	it("offers no roster role when the workspace has identities but no roster", async () => {
		mockMembersRoute([ADA, { ...SAM, roleSource: "PERSON" }]);
		server.use(
			http.get("*/workspaces/:workspaceSlug", () =>
				HttpResponse.json({ ...WORKSPACE, hasRoster: false }),
			),
		);
		const { queryClient } = renderRouteAtWithRouter("/w/acme/admin/members");
		await screen.findByRole("combobox", { name: "Role of Sam Unclaimed" }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(queryClient.isFetching()).toBe(0));
		expect(screen.queryByRole("button", { name: /^Use roster role/u })).toBeNull();
		expect(screen.queryByText("From the connected roster")).toBeNull();
	});

	it("lets the roster set a role again that someone set in Hephaestus", async () => {
		let followed: string | undefined;
		let members = [ADA, { ...SAM, roleSource: "PERSON" as const }];
		mockMembersRoute();
		server.use(
			http.get("*/workspaces/:workspaceSlug/members", () =>
				HttpResponse.json(membershipPage(members)),
			),
			http.delete("*/workspaces/:workspaceSlug/members/:accountId/role-override", ({ params }) => {
				followed = String(params.accountId);
				members = [ADA, SAM];
				return HttpResponse.json(SAM);
			}),
		);
		renderRouteAt("/w/acme/admin/members");
		const user = userEvent.setup();

		await user.click(
			await screen.findByRole(
				"button",
				{ name: "Use roster role for Sam Unclaimed" },
				ROUTE_RENDER_WAIT,
			),
		);

		await waitFor(() => expect(followed).toBe("8"));
		await waitFor(() =>
			expect(
				screen.queryByRole("button", { name: "Use roster role for Sam Unclaimed" }),
			).toBeNull(),
		);
	});

	it("changes a role by account id and refreshes the list", async () => {
		let assigned: AssignRoleRequest | undefined;
		let members = [ADA, SAM];
		let reads = 0;
		const roleAtWorkspacesRead: (string | undefined)[] = [];
		mockMembersRoute();
		server.use(
			http.get("*/workspaces", () => {
				roleAtWorkspacesRead.push(assigned?.role);
				return HttpResponse.json([WORKSPACE]);
			}),
			http.get("*/workspaces/:workspaceSlug/members", () => {
				reads += 1;
				return HttpResponse.json(membershipPage(members));
			}),
			http.post<never, AssignRoleRequest>(
				"*/workspaces/:workspaceSlug/members/assign",
				async ({ request }) => {
					const body = await request.json();
					assigned = body;
					members = [ADA, { ...SAM, role: body.role }];
					return HttpResponse.json({ ...SAM, role: body.role });
				},
			),
		);
		renderRouteAt("/w/acme/admin/members");
		const user = userEvent.setup();

		await user.click(
			await screen.findByRole("combobox", { name: "Role of Sam Unclaimed" }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("option", { name: "Admin" }));

		await waitFor(() => expect(assigned).toStrictEqual({ accountId: "8", role: "ADMIN" }));
		await waitFor(() => expect(reads).toBe(2));
		// The list carries whether the reader is the only owner, which the account deletion shows.
		await waitFor(() => expect(roleAtWorkspacesRead.at(-1)).toBe("ADMIN"));
		await waitFor(() =>
			within(screen.getByRole("combobox", { name: "Role of Sam Unclaimed" })).getByText("Admin"),
		);
	});

	it("asks an owner before making a member an owner and sends the change only once confirmed", async () => {
		const assigned: AssignRoleRequest[] = [];
		mockMembersRoute();
		server.use(
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("OWNER")),
			),
			http.post<never, AssignRoleRequest>(
				"*/workspaces/:workspaceSlug/members/assign",
				async ({ request }) => {
					const body = await request.json();
					assigned.push(body);
					return HttpResponse.json({ ...SAM, role: body.role });
				},
			),
		);
		renderRouteAt("/w/acme/admin/members");
		const user = userEvent.setup();

		await user.click(
			await screen.findByRole("combobox", { name: "Role of Sam Unclaimed" }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("option", { name: "Owner" }));

		const dialog = await screen.findByRole("alertdialog", {
			name: "Make Sam Unclaimed an owner?",
		});
		within(dialog).getByText(/can then delete this workspace/u);
		expect(assigned).toStrictEqual([]);
		// The modal hides the table from the accessibility tree while it asks.
		within(screen.getByRole("combobox", { name: "Role of Sam Unclaimed", hidden: true })).getByText(
			"Member",
		);

		await user.click(within(dialog).getByRole("button", { name: "Make owner" }));

		await waitFor(() => expect(assigned).toStrictEqual([{ accountId: "8", role: "OWNER" }]));
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
	});

	it("asks an owner who has not signed in recently to confirm access, and keeps the role", async () => {
		let assigns = 0;
		mockMembersRoute();
		server.use(
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("OWNER")),
			),
			http.post("*/workspaces/:workspaceSlug/members/assign", () => {
				assigns += 1;
				return HttpResponse.json(
					{
						title: "Confirm access",
						status: 403,
						detail: "This action requires a recent sign-in. Sign in again to confirm access.",
						type: problemType("step-up-required"),
						maxAgeSeconds: 300,
					},
					{ status: 403 },
				);
			}),
		);
		renderRouteAt("/w/acme/admin/members");
		const user = userEvent.setup();

		await user.click(
			await screen.findByRole("combobox", { name: "Role of Sam Unclaimed" }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("option", { name: "Owner" }));
		const dialog = await screen.findByRole("alertdialog", {
			name: "Make Sam Unclaimed an owner?",
		});
		await user.click(within(dialog).getByRole("button", { name: "Make owner" }));

		await screen.findByRole("dialog", { name: "Confirm access" });
		expect(assigns).toBe(1);
		// The refused change is not replayed, and the row still shows the server's role.
		within(screen.getByRole("combobox", { name: "Role of Sam Unclaimed", hidden: true })).getByText(
			"Member",
		);
	});

	it("asks before you lower your own role, and Cancel sends nothing", async () => {
		const own = member("42", { displayName: "The Octocat" }, { role: "ADMIN" });
		let assigns = 0;
		mockMembersRoute([ADA, own]);
		server.use(
			http.post("*/workspaces/:workspaceSlug/members/assign", () => {
				assigns += 1;
				return HttpResponse.json({ ...own, role: "MEMBER" });
			}),
		);
		renderRouteAt("/w/acme/admin/members");
		const user = userEvent.setup();

		await user.click(
			await screen.findByRole("combobox", { name: "Role of The Octocat" }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("option", { name: "Member" }));

		const dialog = await screen.findByRole("alertdialog", { name: "Remove your admin access?" });
		await user.click(within(dialog).getByRole("button", { name: "Cancel" }));

		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		const role = screen.getByRole("combobox", { name: "Role of The Octocat" });
		within(role).getByText("Admin");
		// Focus returns to the member's Role menu, not to an option of its closed list.
		await waitFor(() => expect(document.activeElement).toBe(role));
		expect(assigns).toBe(0);
	});

	it("closes on confirm and reports a refused change as a toast", async () => {
		mockMembersRoute();
		server.use(
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("OWNER")),
			),
			http.post("*/workspaces/:workspaceSlug/members/assign", () =>
				HttpResponse.json(
					{ status: 409, detail: "A workspace needs at least one owner." },
					{ status: 409 },
				),
			),
		);
		renderRouteAt("/w/acme/admin/members");
		const user = userEvent.setup();

		await user.click(
			await screen.findByRole("combobox", { name: "Role of Ada Lovelace" }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("option", { name: "Owner" }));
		const dialog = await screen.findByRole("alertdialog", { name: "Make Ada Lovelace an owner?" });
		await user.click(within(dialog).getByRole("button", { name: "Make owner" }));

		await screen.findByText("We could not change the role");
		screen.getByText("A workspace needs at least one owner.");
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
	});

	it("offers an admin no Owner role and leaves an owner's row read-only", async () => {
		mockMembersRoute([ADA, { ...SAM, role: "OWNER" }]);
		renderRouteAt("/w/acme/admin/members");
		const user = userEvent.setup();

		await user.click(
			await screen.findByRole("combobox", { name: "Role of Ada Lovelace" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByRole("option", { name: "Admin" });
		expect(screen.queryByRole("option", { name: "Owner" })).toBeNull();
		expect(screen.queryByRole("combobox", { name: "Role of Sam Unclaimed" })).toBeNull();
		within(rowOf("Sam Unclaimed")).getByText("Owner");
	});

	it("keeps the list and says so when a role change is refused", async () => {
		mockMembersRoute([{ ...ADA, role: "ADMIN" }, SAM]);
		server.use(
			http.post("*/workspaces/:workspaceSlug/members/assign", () =>
				HttpResponse.json(
					{ status: 409, detail: "A workspace needs at least one owner." },
					{ status: 409 },
				),
			),
		);
		renderRouteAt("/w/acme/admin/members");
		const user = userEvent.setup();

		await user.click(
			await screen.findByRole("combobox", { name: "Role of Ada Lovelace" }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("option", { name: "Member" }));

		await screen.findByText("We could not change the role");
		screen.getByText("Ada Lovelace", { selector: "div" });
	});
});

it("renders the verified nonmember target's members without adding that target to the member list", async () => {
	const requests: string[] = [];
	mockMembersRoute();
	server.use(
		http.get("*/user", () => HttpResponse.json(currentUser)),
		http.get("*/workspaces/tutors", () => HttpResponse.json(TUTORS)),
		http.get("*/workspaces/tutors/members/me", () =>
			HttpResponse.json({ status: 403 }, { status: 403 }),
		),
		http.get("*/workspaces/tutors/members", ({ request }) => {
			requests.push(new URL(request.url).pathname);
			return HttpResponse.json(membershipPage([SAM]));
		}),
	);
	// The app's freshness: the page reuses the rows its loader read instead of reading them again.
	const { router } = renderRouteAtWithRouter(
		"/w/tutors/admin/members",
		testQueryClient({ staleTime: QUERY_STALE_TIME_MS }),
	);
	await screen.findByText("Sam Unclaimed", { selector: "div" }, ROUTE_RENDER_WAIT);
	expect(router.state.location.pathname).toBe("/w/tutors/admin/members");
	screen.getByText("Tutors administration");
	expect(requests).toHaveLength(1);
	expect(requests[0]).toMatch(/\/workspaces\/tutors\/members$/u);
	expect(screen.queryByText("Ada Lovelace", { selector: "div" })).toBeNull();
});

it("reads the rows of the address a link points at, and opens on them", async () => {
	const requests: Record<string, string>[] = [];
	mockMembersRoute();
	server.use(
		http.get("*/workspaces/:workspaceSlug/members", ({ request }) => {
			const params = Object.fromEntries(new URL(request.url).searchParams);
			requests.push(params);
			return HttpResponse.json(membershipPage([SAM], 1, 21, 20));
		}),
	);
	// The app's freshness: the page reuses the rows that the hover read instead of reading them again.
	const { router } = renderRouteAtWithRouter(
		"/w/acme/admin/settings",
		testQueryClient({ staleTime: QUERY_STALE_TIME_MS }),
	);
	await waitFor(() => expect(router.state.status).toBe("idle"), ROUTE_RENDER_WAIT);
	requests.length = 0;
	const search = { q: "  sam ", sort: "username", desc: true, page: 1, size: 20 } as const;

	// What hover intent on a link to the page does.
	await act(async () => {
		await router.preloadRoute({
			to: "/w/$workspaceSlug/admin/members",
			params: { workspaceSlug: "acme" },
			search,
		});
	});
	await waitFor(() =>
		expect(requests).toStrictEqual([{ q: "sam", page: "1", size: "20", sort: "username,desc" }]),
	);

	await act(async () => {
		await router.navigate({
			to: "/w/$workspaceSlug/admin/members",
			params: { workspaceSlug: "acme" },
			search,
		});
	});
	await screen.findByText("Sam Unclaimed", { selector: "div" }, ROUTE_RENDER_WAIT);
	expect(screen.queryByText("Ada Lovelace", { selector: "div" })).toBeNull();
	expect(requests).toHaveLength(1);
});

function mockOwnerRoute(members: Wire<WorkspaceMembership>[] = [ADA, SAM]) {
	mockMembersRoute(members);
	server.use(
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("OWNER")),
		),
	);
}

async function chooseRemove(user: ReturnType<typeof userEvent.setup>, name: string) {
	await user.click(
		await screen.findByRole("button", { name: `Actions for ${name}` }, ROUTE_RENDER_WAIT),
	);
	await user.click(await screen.findByRole("menuitem", { name: "Remove from workspace" }));
	return screen.findByRole("alertdialog", { name: `Remove ${name} from this workspace?` });
}

it("refreshes an already revoked invitation without a failure message", async () => {
	mockOwnerRoute();
	let token: string | undefined = "invitation";
	server.use(
		http.get("*/workspaces/:workspaceSlug/members/join-link", () =>
			HttpResponse.json({ available: true, token }),
		),
		http.delete("*/workspaces/:workspaceSlug/members/join-link", () => {
			token = undefined;
			return HttpResponse.json({ status: 404 }, { status: 404 });
		}),
	);
	renderRouteAt("/w/acme/admin/members");
	const user = userEvent.setup();
	await user.click(await screen.findByRole("button", { name: "Revoke link" }, ROUTE_RENDER_WAIT));
	await screen.findByRole("button", { name: "Create invitation link" });
	expect(screen.queryByText("We could not confirm that the link was revoked.")).toBeNull();
});

describe("removing a member", () => {
	it("removes a member by account id only once confirmed, then shows them as left", async () => {
		const removed: string[] = [];
		const removedAtWorkspacesRead: number[] = [];
		let token: string | undefined = "invitation";
		let members = [ADA, SAM];
		mockOwnerRoute();
		server.use(
			http.get("*/workspaces/:workspaceSlug/members/join-link", () =>
				HttpResponse.json({ available: true, token }),
			),
			http.get("*/workspaces", () => {
				removedAtWorkspacesRead.push(removed.length);
				return HttpResponse.json([WORKSPACE]);
			}),
			http.get("*/workspaces/:workspaceSlug/members", () =>
				HttpResponse.json(membershipPage(members)),
			),
			http.delete("*/workspaces/:workspaceSlug/members/:accountId", ({ params }) => {
				removed.push(String(params.accountId));
				token = undefined;
				members = [ADA, { ...SAM, leftAt: "2026-11-14T10:00:00Z" }];
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt("/w/acme/admin/members");
		const user = userEvent.setup();

		await screen.findByRole("button", { name: "Copy link" }, ROUTE_RENDER_WAIT);
		const dialog = await chooseRemove(user, "Sam Unclaimed");
		within(dialog).getByText(/loses access to this workspace/u);
		// The roster can add a person back at the next sync.
		within(dialog).getByText(
			/If a connected roster includes this person, the next sync can add them again\./u,
		);
		expect(removed).toStrictEqual([]);

		await user.click(within(dialog).getByRole("button", { name: "Remove from workspace" }));

		await screen.findByText("You removed Sam Unclaimed from this workspace");
		expect(removed).toStrictEqual(["8"]);
		await screen.findByRole("button", { name: "Create invitation link" });
		await waitFor(() => expect(removedAtWorkspacesRead.at(-1)).toBe(1));
		// Focus returns to the member's Actions menu, which stays focusable while the removal is out.
		await waitFor(() =>
			expect(document.activeElement).toBe(
				screen.getByRole("button", { name: "Actions for Sam Unclaimed" }),
			),
		);
		await waitFor(() => within(rowOf("Sam Unclaimed")).getByText(/^Left /u));
		await user.click(screen.getByRole("button", { name: "Actions for Sam Unclaimed" }));
		await screen.findByRole("menuitem", { name: "Add back to workspace" });
	});

	it("removes nobody when the reader cancels", async () => {
		let removes = 0;
		mockOwnerRoute();
		server.use(
			http.delete("*/workspaces/:workspaceSlug/members/:accountId", () => {
				removes += 1;
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAt("/w/acme/admin/members");
		const user = userEvent.setup();

		const dialog = await chooseRemove(user, "Sam Unclaimed");
		await user.click(within(dialog).getByRole("button", { name: "Cancel" }));

		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		// Focus returns to the member's Actions menu.
		await waitFor(() =>
			expect(document.activeElement).toBe(
				screen.getByRole("button", { name: "Actions for Sam Unclaimed" }),
			),
		);
		expect(removes).toBe(0);
	});

	it("reports the server's reason when it refuses the removal", async () => {
		mockOwnerRoute([ADA, { ...SAM, role: "OWNER" }]);
		server.use(
			http.delete("*/workspaces/:workspaceSlug/members/:accountId", () =>
				HttpResponse.json(
					{
						title: "Workspace owner required",
						status: 409,
						detail:
							"You cannot remove the last OWNER role from workspace 'acme'. Assign another user as OWNER first.",
					},
					{ status: 409 },
				),
			),
		);
		renderRouteAt("/w/acme/admin/members");
		const user = userEvent.setup();

		const dialog = await chooseRemove(user, "Sam Unclaimed");
		await user.click(within(dialog).getByRole("button", { name: "Remove from workspace" }));

		await screen.findByText("We could not remove Sam Unclaimed");
		screen.getByText(/^You cannot remove the last OWNER role/u);
		expect(within(rowOf("Sam Unclaimed")).queryByText(/^Left /u)).toBeNull();
	});

	it("asks an owner who has not signed in recently to confirm access before removing another owner", async () => {
		mockOwnerRoute([ADA, { ...SAM, role: "OWNER" }]);
		server.use(
			http.delete("*/workspaces/:workspaceSlug/members/:accountId", () =>
				HttpResponse.json(
					{
						title: "Confirm access",
						status: 403,
						detail: "This action requires a recent sign-in. Sign in again to confirm access.",
						type: problemType("step-up-required"),
						maxAgeSeconds: 300,
					},
					{ status: 403 },
				),
			),
		);
		renderRouteAt("/w/acme/admin/members");
		const user = userEvent.setup();

		const dialog = await chooseRemove(user, "Sam Unclaimed");
		await user.click(within(dialog).getByRole("button", { name: "Remove from workspace" }));

		await screen.findByRole("dialog", { name: "Confirm access" });
		expect(screen.queryByText("We could not remove Sam Unclaimed")).toBeNull();
	});

	it("offers an admin no removal of an owner, and nobody a removal of their own row", async () => {
		const own = member("42", { displayName: "The Octocat" }, { role: "ADMIN" });
		mockMembersRoute([ADA, { ...SAM, role: "OWNER" }, own]);
		renderRouteAt("/w/acme/admin/members");

		await screen.findByRole("button", { name: "Actions for Ada Lovelace" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "Actions for Sam Unclaimed" })).toBeNull();
		expect(screen.queryByRole("button", { name: "Actions for The Octocat" })).toBeNull();
	});

	it("asks an owner before adding back a member who left as an owner", async () => {
		const assigned: AssignRoleRequest[] = [];
		mockOwnerRoute([ADA, { ...SAM, role: "OWNER", leftAt: "2026-11-01T10:00:00Z" }]);
		server.use(
			http.post<never, AssignRoleRequest>(
				"*/workspaces/:workspaceSlug/members/assign",
				async ({ request }) => {
					assigned.push(await request.json());
					return HttpResponse.json({ ...SAM, role: "OWNER" });
				},
			),
		);
		renderRouteAt("/w/acme/admin/members");
		const user = userEvent.setup();

		await user.click(
			await screen.findByRole("button", { name: "Actions for Sam Unclaimed" }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("menuitem", { name: "Add back to workspace" }));
		const dialog = await screen.findByRole("alertdialog", {
			name: "Add Sam Unclaimed back as an owner?",
		});
		expect(assigned).toStrictEqual([]);

		await user.click(within(dialog).getByRole("button", { name: "Add back as owner" }));

		await screen.findByText("Sam Unclaimed is back in this workspace");
		expect(assigned).toStrictEqual([{ accountId: "8", role: "OWNER" }]);
	});

	it("adds back a member who left, with the role they had", async () => {
		let assigned: AssignRoleRequest | undefined;
		let members = [ADA, { ...SAM, role: "ADMIN" as const, leftAt: "2026-11-01T10:00:00Z" }];
		mockMembersRoute();
		server.use(
			http.get("*/workspaces/:workspaceSlug/members", () =>
				HttpResponse.json(membershipPage(members)),
			),
			http.post<never, AssignRoleRequest>(
				"*/workspaces/:workspaceSlug/members/assign",
				async ({ request }) => {
					assigned = await request.json();
					members = [ADA, { ...SAM, role: "ADMIN" }];
					return HttpResponse.json({ ...SAM, role: "ADMIN" });
				},
			),
		);
		renderRouteAt("/w/acme/admin/members");
		const user = userEvent.setup();

		await user.click(
			await screen.findByRole("button", { name: "Actions for Sam Unclaimed" }, ROUTE_RENDER_WAIT),
		);
		await user.click(await screen.findByRole("menuitem", { name: "Add back to workspace" }));

		await screen.findByText("Sam Unclaimed is back in this workspace");
		expect(assigned).toStrictEqual({ accountId: "8", role: "ADMIN" });
		await waitFor(() => expect(within(rowOf("Sam Unclaimed")).queryByText(/^Left /u)).toBeNull());
	});
});

describe("public activity answers", () => {
	it("shows what each member answered", async () => {
		mockMembersRoute([
			member("7", { displayName: "Ada Lovelace" }, { publicActivity: "HIDDEN" }),
			member(
				"8",
				{ displayName: "Sam Unclaimed", status: "UNCLAIMED" },
				{ publicActivity: "NOT_ANSWERED" },
			),
		]);
		renderRouteAt("/w/acme/admin/members");

		await screen.findByText("Ada Lovelace", { selector: "div" }, ROUTE_RENDER_WAIT);
		screen.getByRole("columnheader", { name: "Public activity" });
		within(rowOf("Sam Unclaimed")).getByRole("button", { name: "Not answered yet: Sam Unclaimed" });
		within(rowOf("Ada Lovelace")).getByRole("button", { name: "Chose to hide: Ada Lovelace" });
	});

	it("leaves the column out where the workspace does not publish", async () => {
		mockMembersRoute();
		renderRouteAt("/w/acme/admin/members");

		await screen.findByText("Ada Lovelace", { selector: "div" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("columnheader", { name: "Public activity" })).toBeNull();
	});

	it("marks pending members for an instance admin who administers the workspace without a membership", async () => {
		mockMembersRoute();
		server.use(
			http.get("*/user", () => HttpResponse.json(currentUser)),
			http.get("*/workspaces/tutors", () => HttpResponse.json(TUTORS)),
			http.get("*/workspaces/tutors/members/me", () =>
				HttpResponse.json({ status: 403 }, { status: 403 }),
			),
			http.get("*/workspaces/tutors/members", () =>
				HttpResponse.json(membershipPage([{ ...SAM, publicActivity: "NOT_ANSWERED" }])),
			),
		);
		renderRouteAt("/w/tutors/admin/members");

		await screen.findByText("Sam Unclaimed", { selector: "div" }, ROUTE_RENDER_WAIT);
		within(rowOf("Sam Unclaimed")).getByRole("button", { name: "Not answered yet: Sam Unclaimed" });
		// The notice asks members only: this admin has no membership to answer with.
		expect(screen.queryByRole("region", { name: /has a public activity page$/u })).toBeNull();
	});
});

it("keeps Retry pending while the members list loads again", async () => {
	mockMembersRoute();
	const read = {
		count: 0,
		hold: Promise.resolve(),
		answer: () => HttpResponse.json({ status: 503, title: "Request failed" }, { status: 503 }),
	};
	server.use(
		http.get("*/workspaces/:workspaceSlug/members", async () => {
			read.count += 1;
			await read.hold;
			return read.answer();
		}),
	);
	renderRouteAt("/w/acme/admin/members");
	await screen.findByText("We could not load members", undefined, ROUTE_RENDER_WAIT);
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
	read.answer = () => HttpResponse.json(membershipPage([ADA, SAM]));
	try {
		await expectPendingRetry(retry, () => read.count);
	} finally {
		held.resolve();
	}
	// Retry reads again only the list that failed, not the workspace access that loaded.
	expect(requested).not.toContain("/api/workspaces");
	expect(requested).not.toContain("/api/workspaces/acme/members/me");
	await screen.findByText("Ada Lovelace", { selector: "div" }, ROUTE_RENDER_WAIT);
});
