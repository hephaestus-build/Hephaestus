import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { assert, beforeAll, describe, expect, it, vi } from "vitest";
import { exampleReference } from "@/stories/integrations/test-data";

import type { CursorPageDtoPerson, GitHubTeam, Tool, WorkspaceGitLabGroup } from "@/api/types.gen";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { peopleRead } from "@/modules/context/queries/people/people-cache";
import { workspaceToolsOptions } from "@/modules/context/queries/work/work-cache";
import { QUERY_STALE_TIME_MS } from "@/runtime/tanstack-query/query-defaults";
import { deferred, nextFrame } from "@/test/async";
import { ObserverStub } from "@/test/observers";
import { testReadRetry } from "@/test/read-retry";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";
import { preloadPeople } from "./-people-read";

beforeAll(
	async () => loadRouteCode("/w/acme/people", "/w/globex/people"),
	ROUTE_RENDER_WAIT.timeout,
);

const FAILED = "Couldn’t load people";
const NONE = /No people/u;

function directory(name: string): CursorPageDtoPerson {
	return {
		content: [
			{
				key: "account:17:7",
				name,
				accounts: [
					{
						key: "17:7",
						automated: false,
						reference: exampleReference({
							provider: "GITHUB",
							kind: "USER",
							id: "7",
							title: "Tool account",
							nativeLabel: "actor",
						}),
					},
				],
			},
		],
	};
}

const GITHUB = {
	key: "GITHUB",
	name: "GitHub",
	connected: true,
	placeKinds: [],
	types: [],
} satisfies Tool;
const PLATFORM = {
	id: "42",
	name: "Platform",
	organizationId: "17",
	server: "github.com",
	membersVisible: true,
} satisfies GitHubTeam;

/** Acme has GitHub: one organization with one team. */
function github() {
	const acme = "*/workspaces/acme";
	server.use(
		http.get(`${acme}/tools`, () => HttpResponse.json([GITHUB])),
		http.get(`${acme}/work/github/organizations`, () =>
			HttpResponse.json([{ id: "17", name: "Atlas", server: "github.com", membersVisible: true }]),
		),
		http.get(`${acme}/work/github/teams`, () => HttpResponse.json([PLATFORM])),
		http.get(`${acme}/work/github/repositories`, () => HttpResponse.json([])),
		http.get(`${acme}/work/github/memberships`, () => HttpResponse.json([])),
	);
}

/** A member of two workspaces, so the page can move from one to the other. */
function member() {
	server.use(
		http.get("*/workspaces/:workspaceSlug/tools", () => HttpResponse.json([])),
		http.get("*/workspaces", () =>
			HttpResponse.json([workspaceListItem("acme"), workspaceListItem("globex", { id: 2 })]),
		),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("MEMBER")),
		),
	);
	vi.stubGlobal("IntersectionObserver", ObserverStub);
}

/** A read of everybody. The strip of an admin reads the same list, always narrowed to one group. */
function readsEverybody({ searchParams }: URL) {
	return !searchParams.has("withoutMembership") && !searchParams.has("unlinked");
}

/** A read of the strip: the first three people of one group. */
function readsForStrip({ searchParams }: URL) {
	return searchParams.get("size") === "3";
}

/** What the strip asked for, each group once, in the order of the strip. */
function stripReads(requests: readonly URL[]) {
	const asked = new Map(
		requests.filter(readsForStrip).map(({ search, searchParams }) => [
			search,
			{
				withoutMembership: searchParams.get("withoutMembership"),
				unlinked: searchParams.getAll("unlinked"),
			},
		]),
	);
	return [...asked.values()].sort(
		(first, second) => first.unlinked.length - second.unlinked.length,
	);
}

/** The list of the page, narrowed to the members without an account in GitHub. */
function listsMembersWithoutAccount({ searchParams }: URL) {
	return searchParams.get("size") === "40" && searchParams.get("unlinked") === "GITHUB";
}

/** The list of the page, narrowed to the accounts that no member connected. */
function listsAccountsWithoutMember({ searchParams }: URL) {
	return searchParams.get("size") === "40" && searchParams.get("withoutMembership") === "true";
}

/** One page of the people list with these names, and more behind it if `more`. */
function peopleNamed(names: readonly string[], more = false): CursorPageDtoPerson {
	return {
		content: names.map((name, index) => ({ key: `account:17:${index}`, name, accounts: [] })),
		nextCursor: more ? "next" : undefined,
	};
}

/**
 * An admin of Acme, which has GitHub. The strip above the list reads the first three members with
 * an account to connect, and `members` answers that read. Every other read gets `list`.
 */
function adminWithStrip(
	members: () => Response | Promise<Response>,
	list: () => Response = () => HttpResponse.json(directory("Jane Doe")),
) {
	member();
	github();
	const requests: URL[] = [];
	server.use(
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces/acme/people", async ({ request }) => {
			const url = new URL(request.url);
			requests.push(url);
			return readsForStrip(url) ? members() : list();
		}),
	);
	return requests;
}

testReadRetry({
	path: "/w/acme/people",
	endpoint: "*/workspaces/acme/people",
	heading: "People",
	loaded: { role: "link", name: /^Jane Doe/u },
	refusalTitle: "You do not have access to people",
	prepare: member,
	success: () => HttpResponse.json(directory("Jane Doe")),
});

const REFRESH_FAILED = "Couldn’t refresh people";

/** Acme's people, read once, then read again through their generated key with `answer`. */
async function refreshWith(answer: () => Response) {
	member();
	let refreshing = false;
	server.use(
		http.get("*/workspaces/:workspaceSlug/people", () =>
			refreshing ? answer() : HttpResponse.json(directory("Jane Doe")),
		),
	);
	const { queryClient } = renderRouteAtWithRouter("/w/acme/people");
	await screen.findByRole("link", { name: /^Jane Doe/u }, ROUTE_RENDER_WAIT);
	refreshing = true;
	await act(async () =>
		queryClient.invalidateQueries({
			queryKey: peopleRead("acme").queryKey,
			exact: true,
		}),
	);
	return {
		succeed: () => {
			refreshing = false;
		},
	};
}

describe("a refresh of the people page", () => {
	it("keeps the people on screen when it fails, until a retry reads them", async () => {
		const user = userEvent.setup();
		const { succeed } = await refreshWith(() => new HttpResponse(null, { status: 503 }));

		await screen.findByText(REFRESH_FAILED);
		screen.getByRole("link", { name: /^Jane Doe/u });

		succeed();
		const retryResponse = deferred<Response>();
		server.use(http.get("*/workspaces/acme/people", async () => retryResponse.promise));
		await user.click(screen.getByRole("button", { name: "Retry" }));
		const retrying = await screen.findByRole("button", { name: "Retrying…" });
		expect(retrying.getAttribute("aria-disabled")).toBe("true");
		screen.getByRole("link", { name: /^Jane Doe/u });

		retryResponse.resolve(HttpResponse.json(directory("Jane Doe")));
		await waitFor(() => expect(screen.queryByText(REFRESH_FAILED)).toBeNull());
		screen.getByRole("link", { name: /^Jane Doe/u });
	});

	it("keeps the refusal without another request and never restores the people on Back during an outage", async () => {
		member();
		const read = vi
			.fn<() => Response>()
			.mockReturnValueOnce(HttpResponse.json(directory("Jane Doe")))
			.mockReturnValueOnce(HttpResponse.json({ status: 403 }, { status: 403 }))
			.mockReturnValueOnce(HttpResponse.json({ status: 503 }, { status: 503 }));
		server.use(
			http.get("*/workspaces/acme/people", read),
			http.get("*/workspaces/globex/people", () => HttpResponse.json({ content: [] })),
		);
		const { queryClient, router } = renderRouteAtWithRouter(
			"/w/acme/people",
			testQueryClient({ staleTime: QUERY_STALE_TIME_MS }),
		);
		await screen.findByRole("link", { name: /^Jane Doe/u }, ROUTE_RENDER_WAIT);
		const { queryKey } = peopleRead("acme");
		await act(async () => queryClient.invalidateQueries({ queryKey, exact: true }));
		await screen.findByText("You do not have access to people");
		await waitFor(() => expect(queryClient.getQueryData(queryKey)).toBeUndefined());
		expect(queryClient.getQueryState(queryKey)).toMatchObject({
			status: "error",
			error: { status: 403 },
			fetchStatus: "idle",
		});
		expect(read).toHaveBeenCalledTimes(2);

		await act(async () => router.history.push("/w/globex/people"));
		await screen.findByText(NONE);
		await act(async () => router.history.back());
		await screen.findByText(FAILED);
		expect(read).toHaveBeenCalledTimes(3);
		expect(queryClient.getQueryData(queryKey)).toBeUndefined();
		expect(screen.queryByRole("link", { name: /^Jane Doe/u })).toBeNull();
		expect(screen.queryByText("Jane Doe")).toBeNull();
		expect(screen.queryByText(REFRESH_FAILED)).toBeNull();
		expect(screen.queryByText(NONE)).toBeNull();
	});

	it.each([401, 403, 404])(
		"hides the people when it is refused with %i, and offers no retry",
		async (status) => {
			await refreshWith(() =>
				HttpResponse.json(
					{ type: "about:blank", title: "Refused", status },
					{ status, headers: { "Content-Type": "application/problem+json" } },
				),
			);

			await waitFor(() => expect(screen.queryByRole("link", { name: /^Jane Doe/u })).toBeNull());
			expect(screen.queryByText("Jane Doe")).toBeNull();
			expect(screen.queryByText(REFRESH_FAILED)).toBeNull();
			expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
		},
	);
});

describe("the people page", () => {
	it("offers a retry when the people cannot be read, and never says there are none", async () => {
		const user = userEvent.setup();
		member();
		server.use(
			http.get("*/workspaces/:workspaceSlug/people", () =>
				HttpResponse.json(directory("Jane Doe")),
			),
		);
		// Added last, so it answers first: the first read fails once and then reads.
		server.use(
			http.get(
				"*/workspaces/:workspaceSlug/people",
				() => new HttpResponse(null, { status: 503 }),
				{
					once: true,
				},
			),
		);
		renderRouteAtWithRouter("/w/acme/people");

		await screen.findByText(FAILED, undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByText(NONE)).toBeNull();
		await user.click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByRole("link", { name: /^Jane Doe/u });
		expect(screen.queryByText(FAILED)).toBeNull();
	});

	it("says there are no people when the workspace has none", async () => {
		member();
		server.use(
			http.get("*/workspaces/:workspaceSlug/people", () => HttpResponse.json({ content: [] })),
		);
		renderRouteAtWithRouter("/w/acme/people");

		await screen.findByText(NONE, undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByText(FAILED)).toBeNull();
	});

	it("asks an admin's list without hidden people too", async () => {
		member();
		const requests: URL[] = [];
		server.use(
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("ADMIN")),
			),
			http.get("*/workspaces/:workspaceSlug/people", ({ request }) => {
				requests.push(new URL(request.url));
				return HttpResponse.json(directory("Jane Doe"));
			}),
		);
		renderRouteAtWithRouter("/w/acme/people");

		await screen.findByRole("link", { name: /^Jane Doe/u }, ROUTE_RENDER_WAIT);
		expect(
			requests.filter(readsEverybody).map((url) => url.searchParams.get("hidden")),
		).toStrictEqual(["false"]);
	});

	it("shows neither the last workspace's people nor none when the next workspace's read fails", async () => {
		const user = userEvent.setup();
		member();
		server.use(
			http.get("*/workspaces/acme/people", () => HttpResponse.json(directory("Jane Doe"))),
			http.get("*/workspaces/globex/people", () => new HttpResponse(null, { status: 503 }), {
				once: true,
			}),
			http.get("*/workspaces/globex/people", () => HttpResponse.json(directory("Bob Smith"))),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/people");
		await screen.findByRole("link", { name: /^Jane Doe/u }, ROUTE_RENDER_WAIT);

		await act(async () => router.history.push("/w/globex/people"));
		await screen.findByText(FAILED, undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("link", { name: /^Jane Doe/u })).toBeNull();
		expect(screen.queryByText("Jane Doe")).toBeNull();
		expect(screen.queryByText(NONE)).toBeNull();

		await user.click(screen.getByRole("button", { name: "Retry" }));
		await screen.findByRole("link", { name: /^Bob Smith/u });
		expect(screen.queryByText(FAILED)).toBeNull();
	});
});

it("reads its people when a link to it is pointed at, and opens on them", async () => {
	member();
	const reads: string[] = [];
	server.use(
		http.get("*/workspaces/globex/people", () => {
			reads.push("globex");
			return HttpResponse.json({ content: [] });
		}),
		http.get("*/workspaces/acme/people", () => {
			reads.push("acme");
			return HttpResponse.json(directory("Jane Doe"));
		}),
	);
	// The app's freshness: the page reuses the people that the hover read instead of reading them again.
	const { router } = renderRouteAtWithRouter(
		"/w/globex/people",
		testQueryClient({ staleTime: QUERY_STALE_TIME_MS }),
	);
	await screen.findByText(NONE, undefined, ROUTE_RENDER_WAIT);
	await waitFor(() => expect(router.state.status).toBe("idle"), ROUTE_RENDER_WAIT);

	// What hover intent on a link to the page does.
	await act(async () => {
		await router.preloadRoute({
			to: "/w/$workspaceSlug/people",
			params: { workspaceSlug: "acme" },
		});
	});
	await waitFor(() => expect(reads).toStrictEqual(["globex", "acme"]));

	await act(async () => {
		await router.navigate({ to: "/w/$workspaceSlug/people", params: { workspaceSlug: "acme" } });
	});
	await screen.findByRole("link", { name: /^Jane Doe/u }, ROUTE_RENDER_WAIT);
	expect(reads).toStrictEqual(["globex", "acme"]);
});

it("keeps the name and the team while following the server cursor", async () => {
	member();
	github();
	const user = userEvent.setup();
	const reads: URLSearchParams[] = [];
	const everybody = vi.fn(() => HttpResponse.json({ content: [] }));
	const [jane] = directory("Jane Doe").content;
	const row = (key: string, name: string) => ({
		person: { ...jane, key, name },
		memberships: [{ accountKey: "17:7" }],
	});
	server.use(
		http.get("*/workspaces/acme/people", everybody),
		http.get(
			"*/workspaces/acme/work/github/teams/42/members",
			({ request }) => {
				reads.push(new URL(request.url).searchParams);
				return HttpResponse.json({ content: [row("one.7", "Jane Doe")], nextCursor: "a/b=3" });
			},
			{ once: true },
		),
		http.get("*/workspaces/acme/work/github/teams/42/members", ({ request }) => {
			reads.push(new URL(request.url).searchParams);
			return HttpResponse.json({ content: [row("other.9", "Jane Two")] });
		}),
	);
	renderRouteAtWithRouter("/w/acme/people?tool=GITHUB&team=42&q=Jane");
	await user.click(
		await screen.findByRole("button", { name: "Show more people" }, ROUTE_RENDER_WAIT),
	);
	await screen.findByRole("link", { name: /^Jane Two/u });
	screen.getByRole("link", { name: /^Jane Doe/u });
	expect(reads.map((params) => [params.get("q"), params.get("cursor")])).toStrictEqual([
		["Jane", null],
		["Jane", "a/b=3"],
	]);
	// The members of the team are the list: the page does not read everybody beside them.
	expect(everybody).not.toHaveBeenCalled();
});

it("keeps the team in the address as the reader wrote it when the page writes the address", async () => {
	member();
	github();
	const user = userEvent.setup();
	server.use(
		http.get("*/workspaces/acme/work/github/teams/42/members", () =>
			HttpResponse.json({ content: [] }),
		),
	);
	const { router } = renderRouteAtWithRouter("/w/acme/people?tool=GITHUB&team=42");
	await user.type(await screen.findByLabelText("Search people", undefined, ROUTE_RENDER_WAIT), "J");

	await waitFor(() =>
		expect(new URLSearchParams(router.state.location.searchStr).get("q")).toBe("J"),
	);
	// Text in the address would be in quotes: `team="42"`.
	expect(new URLSearchParams(router.state.location.searchStr).get("team")).toBe("42");
});

it("asks for the tools once, through the workspace layout", async () => {
	member();
	github();
	const tools = vi.fn(() => HttpResponse.json([GITHUB]));
	server.use(
		http.get("*/workspaces/acme/tools", tools),
		http.get("*/workspaces/acme/people", () => HttpResponse.json(directory("Jane Doe"))),
	);
	renderRouteAtWithRouter("/w/acme/people");
	await screen.findByRole("link", { name: /^Jane Doe/u }, ROUTE_RENDER_WAIT);
	// The filter is there, so the lists of the tool were read from that one answer.
	await screen.findByRole("navigation", { name: "Filters" });
	expect(tools).toHaveBeenCalledOnce();
});

it("keeps the directory during a tools outage and hides it when the retry is refused", async () => {
	member();
	const user = userEvent.setup();
	server.use(http.get("*/workspaces/acme/people", () => HttpResponse.json(directory("Jane Doe"))));
	const { queryClient } = renderRouteAtWithRouter("/w/acme/people");
	await screen.findByRole("link", { name: /^Jane Doe/u }, ROUTE_RENDER_WAIT);
	const { queryKey } = workspaceToolsOptions("acme");
	server.use(http.get("*/workspaces/acme/tools", () => new HttpResponse(null, { status: 503 })));
	await act(async () => queryClient.invalidateQueries({ queryKey, exact: true }));
	await screen.findByText("Couldn’t refresh filters");
	screen.getByRole("link", { name: /^Jane Doe/u });
	server.use(
		http.get("*/workspaces/acme/tools", () => HttpResponse.json({ status: 403 }, { status: 403 })),
	);
	await user.click(screen.getByRole("button", { name: "Retry" }));
	await screen.findByText("You do not have access to filters");
	expect(screen.queryByRole("link", { name: /^Jane Doe/u })).toBeNull();
});

it("reads nothing ahead when the address names a team", async () => {
	const read = vi.fn(() => HttpResponse.json(directory("Jane Doe")));
	const teams = vi.fn(() => HttpResponse.json([PLATFORM]));
	github();
	server.use(
		http.get("*/workspaces/acme/people", read),
		http.get("*/workspaces/acme/work/github/teams", teams),
	);
	await preloadPeople(testQueryClient(), "acme", true);
	expect(read).not.toHaveBeenCalled();
	// The lists of a tool wait for the page, which has the tools from the workspace layout.
	expect(teams).not.toHaveBeenCalled();
});

it("discards refused people even when the preload has no mounted page", async () => {
	const client = testQueryClient({ staleTime: 0 });
	const people = peopleRead("acme").queryKey;
	server.use(http.get("*/workspaces/acme/people", () => HttpResponse.json(directory("Jane Doe"))));
	await preloadPeople(client, "acme", false);
	expect(client.getQueryData(people)).toBeDefined();
	for (const status of [403, 503]) {
		server.use(
			http.get("*/workspaces/acme/people", () => HttpResponse.json({ status }, { status })),
		);
		await preloadPeople(client, "acme", false);
		expect(client.getQueryState(people)?.error).toMatchObject({ status });
		expect(client.getQueryData(people)).toBeUndefined();
	}
});

/** Acme with GitHub, where nobody is in the team Platform. */
function emptyTeam() {
	member();
	github();
	server.use(
		http.get("*/workspaces/acme/people", () => HttpResponse.json({ content: [] })),
		http.get("*/workspaces/acme/work/github/teams/42/members", () =>
			HttpResponse.json({ content: [] }),
		),
	);
}

describe("a team in workspace activity", () => {
	const address = "/w/acme/people?detail=github.team:42";

	it("lets an admin hide the team where it is, and reads the teams again", async () => {
		const user = userEvent.setup();
		emptyTeam();
		let hidden = false;
		const writes: unknown[] = [];
		server.use(
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("ADMIN")),
			),
			http.get("*/workspaces/acme", () => HttpResponse.json(workspaceListItem("acme"))),
			http.get("*/workspaces/acme/work/github/teams", () =>
				HttpResponse.json([{ ...PLATFORM, hidden }]),
			),
			http.patch("*/workspaces/acme/work/github/teams/42", async ({ request }) => {
				writes.push(await request.json());
				hidden = true;
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAtWithRouter(address);
		const panel = within(
			await screen.findByRole("dialog", { name: "Platform" }, ROUTE_RENDER_WAIT),
		);
		panel.getByText("Shown in workspace activity");
		await user.click(panel.getByRole("button", { name: "Hide Platform from workspace activity" }));
		await panel.findByRole("button", { name: "Show Platform in workspace activity" });
		panel.getByText("Hidden from workspace activity");
		expect(writes).toStrictEqual([{ hidden: true }]);
	});

	it("offers a member no way to hide it", async () => {
		emptyTeam();
		renderRouteAtWithRouter(address);
		const panel = within(
			await screen.findByRole("dialog", { name: "Platform" }, ROUTE_RENDER_WAIT),
		);
		await panel.findByText("No people here");
		expect(panel.queryByText("Shown in workspace activity")).toBeNull();
		expect(panel.queryByRole("button", { name: /workspace activity/u })).toBeNull();
	});
});

describe("a GitLab group", () => {
	it("lists its members from its own address and lets an admin hide it there", async () => {
		const user = userEvent.setup();
		member();
		let hidden = false;
		const writes: unknown[] = [];
		const everybody = vi.fn((_: { request: Request }) => HttpResponse.json({ content: [] }));
		const [jane] = directory("Jane Doe").content;
		const acme = "*/workspaces/acme";
		server.use(
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("ADMIN")),
			),
			http.get(acme, () => HttpResponse.json(workspaceListItem("acme"))),
			http.get(`${acme}/tools`, () =>
				HttpResponse.json([{ ...GITHUB, key: "GITLAB", name: "GitLab" }]),
			),
			http.get(`${acme}/work/gitlab/groups`, () =>
				HttpResponse.json([
					{
						id: "subgroup-12",
						name: "Compute",
						path: "lab/compute",
						server: "gitlab.com",
						membersVisible: true,
						hidden,
					} satisfies WorkspaceGitLabGroup,
				]),
			),
			http.get(`${acme}/work/gitlab/projects`, () => HttpResponse.json([])),
			http.get(`${acme}/work/gitlab/memberships`, () => HttpResponse.json([])),
			http.get(`${acme}/people`, everybody),
			http.get(`${acme}/work/gitlab/groups/subgroup-12/members`, () =>
				HttpResponse.json({ content: [{ person: jane, memberships: [] }] }),
			),
			http.patch(`${acme}/work/gitlab/groups/subgroup-12`, async ({ request }) => {
				writes.push(await request.json());
				hidden = true;
				return new HttpResponse(null, { status: 204 });
			}),
		);
		renderRouteAtWithRouter(
			"/w/acme/people?tool=GITLAB&group=subgroup-12&detail=gitlab.group:subgroup-12",
		);
		const panel = within(await screen.findByRole("dialog", { name: "Compute" }, ROUTE_RENDER_WAIT));
		await panel.findByRole("link", { name: /^Jane Doe/u });
		await user.click(panel.getByRole("button", { name: "Hide Compute from workspace activity" }));
		await panel.findByRole("button", { name: "Show Compute in workspace activity" });
		expect(writes).toStrictEqual([{ hidden: true }]);
		// The members of the group are the list: the page does not read everybody beside them.
		expect(
			everybody.mock.calls.filter(([{ request }]) => readsEverybody(new URL(request.url))),
		).toStrictEqual([]);
	});
});

describe("the strip of what is not set up", () => {
	const STRIP = { name: "Accounts to connect" };
	const GROUP = { level: 2, name: "Members with an account to connect" };
	const SEARCH = { name: "Search people" };

	it("names the members with an account to connect for an admin and opens their list", async () => {
		const user = userEvent.setup();
		const requests = adminWithStrip(() =>
			HttpResponse.json(peopleNamed(["Jonas Weber", ""], true)),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/people");

		const strip = within(await screen.findByRole("region", STRIP, ROUTE_RENDER_WAIT));
		expect(strip.getByRole("listitem").textContent).toContain(
			"Jonas Weber, Unnamed member and more",
		);
		// One read, and none for the accounts without a member: some of those are people outside.
		expect(stripReads(requests)).toStrictEqual([{ withoutMembership: null, unlinked: ["GITHUB"] }]);

		await user.click(strip.getByRole("link", { name: "Show these members" }));
		await screen.findByRole("heading", GROUP);
		// The list of the group says what the strip said, so the strip leaves.
		expect(screen.queryByRole("region", STRIP)).toBeNull();
		expect(router.state.location.search).toMatchObject({ show: "members-without-account" });
		await waitFor(() => expect(requests.some(listsMembersWithoutAccount)).toBe(true));

		await user.click(screen.getByRole("button", { name: "Clear" }));
		await waitFor(() => expect(router.state.location.search).not.toHaveProperty("show"));
		await screen.findByRole("region", STRIP);
	});

	it("is not there when no member has an account to connect", async () => {
		adminWithStrip(() => HttpResponse.json(peopleNamed([])));
		renderRouteAtWithRouter("/w/acme/people");

		await screen.findByRole("link", { name: /^Jane Doe/u }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("region", STRIP)).toBeNull();
	});

	it("holds the list until the strip is read, so that the strip does not push it down", async () => {
		const answer = deferred<Response>();
		const requests = adminWithStrip(async () => answer.promise);
		const teams = deferred();
		server.use(
			http.get("*/workspaces/acme/work/github/teams", () => {
				teams.resolve();
				return HttpResponse.json([PLATFORM]);
			}),
		);
		renderRouteAtWithRouter("/w/acme/people");

		// The filters are in, so only the strip holds the list back.
		await teams.promise;
		await waitFor(() => expect(stripReads(requests)).toHaveLength(1));
		await act(async () => nextFrame());
		expect(requests.filter(readsEverybody)).toStrictEqual([]);

		answer.resolve(HttpResponse.json(peopleNamed(["Ada Lindqvist"])));
		await screen.findByRole("region", STRIP, ROUTE_RENDER_WAIT);
		await screen.findByRole("link", { name: /^Jane Doe/u });
	});

	it("keeps the list when the strip is read for the first time after the list is there", async () => {
		const user = userEvent.setup();
		const answer = deferred<Response>();
		const requests = adminWithStrip(async () => answer.promise);
		renderRouteAtWithRouter("/w/acme/people?show=members-without-account");

		// The list of the group has no strip, so nothing has asked for the strip yet.
		await screen.findByRole("heading", GROUP, ROUTE_RENDER_WAIT);
		const search = screen.getByRole("searchbox", SEARCH);
		expect(stripReads(requests)).toStrictEqual([]);

		await user.click(screen.getByRole("button", { name: "Clear" }));
		await waitFor(() => expect(stripReads(requests)).toHaveLength(1));
		await act(async () => nextFrame());
		// The same field, not a new one: the list did not leave while the strip reads.
		expect(screen.getByRole("searchbox", SEARCH)).toBe(search);

		answer.resolve(HttpResponse.json(peopleNamed(["Jonas Weber"])));
		await screen.findByRole("region", STRIP);
		expect(screen.getByRole("searchbox", SEARCH)).toBe(search);
	});

	it("says that the group could not be read, and keeps the list while Retry reads it again", async () => {
		const user = userEvent.setup();
		const again = deferred<Response>();
		let members: Response | Promise<Response> = new HttpResponse(null, { status: 503 });
		adminWithStrip(async () => members);
		renderRouteAtWithRouter("/w/acme/people");

		const strip = within(await screen.findByRole("region", STRIP, ROUTE_RENDER_WAIT));
		strip.getByText("Couldn’t load the accounts to connect");
		expect(strip.queryByRole("listitem")).toBeNull();
		await screen.findByRole("link", { name: /^Jane Doe/u });
		const search = screen.getByRole("searchbox", SEARCH);

		members = again.promise;
		await user.click(strip.getByRole("button", { name: "Retry" }));
		await act(async () => nextFrame());
		expect(screen.getByRole("searchbox", SEARCH)).toBe(search);

		again.resolve(HttpResponse.json(peopleNamed(["Jonas Weber"])));
		await screen.findByText("Jonas Weber");
		expect(screen.getByRole("searchbox", SEARCH)).toBe(search);
	});

	it("lists the accounts without a member from the filter of the list, not in the strip", async () => {
		const user = userEvent.setup();
		const requests = adminWithStrip(() => HttpResponse.json(peopleNamed([])));
		const { router } = renderRouteAtWithRouter("/w/acme/people");

		await user.click(await screen.findByRole("combobox", { name: "Show" }, ROUTE_RENDER_WAIT));
		await user.click(await screen.findByRole("option", { name: "Accounts without a member" }));
		await screen.findByRole("heading", { level: 2, name: "Accounts without a member" });
		expect(router.state.location.search).toMatchObject({ show: "accounts-without-member" });
		await waitFor(() => expect(requests.some(listsAccountsWithoutMember)).toBe(true));

		await user.click(screen.getByRole("combobox", { name: "Show" }));
		await user.click(await screen.findByRole("option", { name: "Everyone" }));
		await waitFor(() => expect(router.state.location.search).not.toHaveProperty("show"));
	});

	it("says which account a member has not connected, only in the list of that group", async () => {
		const jane = directory("Jane Doe").content[0];
		assert.isDefined(jane);
		adminWithStrip(
			() => HttpResponse.json(peopleNamed([])),
			() =>
				HttpResponse.json({
					content: [
						{
							...jane,
							links: [
								{ tool: "GITHUB", server: "github.com", linked: true },
								{ tool: "GITLAB", server: "gitlab.example.org", linked: false },
							],
						},
					],
				}),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/people?show=members-without-account");

		const row = within(
			await screen.findByRole("row", { name: /Jane Doe/u }, ROUTE_RENDER_WAIT),
		).getByRole("rowheader");
		expect(row.textContent).toContain("Not connected: GitLab on gitlab.example.org");

		await act(async () =>
			router.navigate({ to: "/w/$workspaceSlug/people", params: { workspaceSlug: "acme" } }),
		);
		await waitFor(() => expect(screen.queryByRole("heading", GROUP)).toBeNull());
		expect(screen.getByRole("row", { name: /Jane Doe/u }).textContent).not.toContain(
			"Not connected",
		);
	});

	it("leads back to the list of the group from the page of a person", async () => {
		const user = userEvent.setup();
		const jane = directory("Jane Doe").content[0];
		adminWithStrip(() => HttpResponse.json(peopleNamed([])));
		server.use(http.get("*/workspaces/acme/people/:personKey", () => HttpResponse.json(jane)));
		const { router } = renderRouteAtWithRouter("/w/acme/people?show=members-without-account");

		await user.click(await screen.findByRole("link", { name: /^Jane Doe/u }, ROUTE_RENDER_WAIT));
		const panel = within(await screen.findByRole("dialog", { name: "Jane Doe" }));
		const [page] = await panel.findAllByRole("link", { name: "Open as page" });
		assert.isDefined(page);
		expect(page.getAttribute("href")).toContain("show=members-without-account");

		await user.click(page);
		await user.click(await screen.findByRole("button", { name: "Back to People" }));
		await screen.findByRole("heading", GROUP);
		expect(router.state.location.search).toMatchObject({ show: "members-without-account" });
	});

	it("asks a member for nothing, also when the address names a group", async () => {
		member();
		const requests: URL[] = [];
		server.use(
			http.get("*/workspaces/acme/people", ({ request }) => {
				requests.push(new URL(request.url));
				return HttpResponse.json(directory("Jane Doe"));
			}),
		);
		renderRouteAtWithRouter("/w/acme/people?show=members-without-account");

		await screen.findByRole("link", { name: /^Jane Doe/u }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("region", STRIP)).toBeNull();
		expect(screen.queryByRole("heading", GROUP)).toBeNull();
		expect(screen.queryByRole("combobox", { name: "Show" })).toBeNull();
		expect(requests.every(readsEverybody)).toBe(true);
	});

	it("does not ask who has an account to connect when no tool is connected", async () => {
		member();
		const requests: URL[] = [];
		server.use(
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("ADMIN")),
			),
			http.get("*/workspaces/acme/people", ({ request }) => {
				requests.push(new URL(request.url));
				return HttpResponse.json(peopleNamed([]));
			}),
		);
		const { router } = renderRouteAtWithRouter("/w/acme/people");

		await screen.findByText(NONE, undefined, ROUTE_RENDER_WAIT);
		expect(stripReads(requests)).toStrictEqual([]);

		// The address of that list then opens everybody, without the name of a group above it.
		await act(async () =>
			router.navigate({
				to: "/w/$workspaceSlug/people",
				params: { workspaceSlug: "acme" },
				search: { show: "members-without-account" },
			}),
		);
		await screen.findByText(NONE);
		expect(screen.queryByRole("heading", GROUP)).toBeNull();
		expect(screen.queryByText("Nothing to set up")).toBeNull();
	});
});
