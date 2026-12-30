import { focusManager } from "@tanstack/react-query";
import { createMemoryHistory, createRouter } from "@tanstack/react-router";
import { act, cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http, type HttpResponseResolver, type PathParams } from "msw";
import { beforeAll, assert, describe, expect, it, vi } from "vitest";
import { exampleReference, exampleWireReference } from "@/stories/integrations/test-data";

import {
	getPublicActivityPersonQueryKey,
	getPublicActivityPersonWorkInfiniteQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type {
	PublicActivity,
	PublicActivityPersonDetail,
	CursorPageDtoPublicActivityWork,
	PublicActivityOnboardingRequest,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { ROUTER_SEARCH } from "@/lib/router-search";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { consentOutstanding, unauthenticatedUser } from "@/mocks/handlers";
import { server } from "@/mocks/server";
import { routeTree } from "@/routeTree.gen";
import { apiPathOf } from "@/test/api-path";
import { deferred } from "@/test/async";
import { precedes } from "@/test/dom";
import { ObserverStub } from "@/test/observers";
import { expectPendingRetry, holdReadRetry } from "@/test/read-retry";
import {
	loadRouteCode,
	ROUTE_RENDER_WAIT,
	renderRouteAtWithRouter,
	testQueryClient,
} from "@/test/router-harness";

beforeAll(
	async () =>
		loadRouteCode(
			"/w/acme",
			"/w/acme/work?view=yours",
			"/w/acme/onboarding",
			"/workspaces/new",
			"/login",
			"/consent",
		),
	ROUTE_RENDER_WAIT.timeout,
);

const counts = {
	contributions: 5,
	pullRequestsOpened: 2,
	pullRequestsMerged: 1,
	pullRequestsReviewed: 3,
	peopleHelped: 2,
	issuesOpened: 0,
	activeWeeks: 1,
};

function person(login: string, name: string, overrides: Partial<typeof counts> = {}) {
	return {
		login,
		reference: exampleWireReference({
			provider: "GITHUB",
			kind: "person",
			id: login,
			title: name,
			url: `https://github.com/${login}`,
		}),
		counts: { ...counts, ...overrides },
		weeks: [{ start: "2026-09-21T00:00:00Z", contributions: counts.contributions }],
	};
}

function publicActivity(overrides: Partial<Wire<PublicActivity>> = {}): Wire<PublicActivity> {
	return {
		workspaceName: "Acme",

		allowSearchEngines: false,
		from: "2026-09-01T00:00:00Z",
		to: "2026-10-01T00:00:00Z",
		coverage: { completeRepositories: 1, totalRepositories: 1 },
		highlights: { firstContributors: [] },
		repositories: [
			{
				key: "acme/api",
				reference: exampleWireReference({
					provider: "GITHUB",
					kind: "scm.repository",
					id: "acme/api",
					title: "acme/api",
				}),
			},
			{
				key: "acme/web",
				reference: exampleWireReference({
					provider: "GITHUB",
					kind: "scm.repository",
					id: "acme/web",
					title: "acme/web",
				}),
			},
		],
		people: [
			person("ada", "Ada Lovelace"),
			person("bob", "Bob Brenner", { contributions: 8, pullRequestsReviewed: 9 }),
		],
		...overrides,
	};
}

function personDetail(
	login = "ada",
	overrides: Partial<Wire<PublicActivityPersonDetail>> = {},
): Wire<PublicActivityPersonDetail> {
	return {
		from: "2026-09-01T00:00:00Z",
		to: "2026-10-01T00:00:00Z",
		person: {
			login,
			reference: exampleWireReference({
				provider: "GITHUB",
				kind: "person",
				id: login,
				title: login === "ada" ? "Ada Lovelace" : "Bob Brenner",
				url: `https://github.com/${login}`,
			}),
		},
		counts,
		breakdown: { approvals: 2, changeRequests: 1, commentReviews: 0 },
		weeks: [
			{
				start: "2026-09-21T00:00:00Z",
				counts,
				breakdown: { approvals: 2, changeRequests: 1, commentReviews: 0 },
			},
		],
		repositories: [
			{
				rowKey: "1",
				repository: {
					key: "acme/api",
					reference: exampleWireReference({
						provider: "GITHUB",
						kind: "scm.repository",
						id: "acme/api",
						title: "acme/api",
					}),
				},
				counts,
			},
		],
		supportedKinds: [
			"PULL_REQUEST_OPENED",
			"PULL_REQUEST_MERGED",
			"REVIEW_APPROVED",
			"REVIEW_CHANGES_REQUESTED",
			"REVIEW_COMMENTED",
			"ISSUE_OPENED",
		],
		...overrides,
	};
}

function publicWork(title = "Public work", cursor?: string): Wire<CursorPageDtoPublicActivityWork> {
	return {
		content: [
			{
				id: "pr:42",
				lastOccurredAt: "2026-09-21T10:00:00Z",
				work: {
					type: "PULL_REQUEST",
					reference: exampleWireReference({
						provider: "GITHUB",
						kind: "scm.pull_request",
						id: "42",
						nativeLabel: "#42",
						title,
						url: "https://github.com/acme/api/pull/42",
						state: { code: "OPEN", name: "Open" },
					}),
					state: "OPEN",
					isDraft: false,

					repository: {
						key: "acme/api",
						reference: exampleWireReference({
							provider: "GITHUB",
							kind: "scm.repository",
							id: "acme/api",
							title: "acme/api",
						}),
					},
				},
				actions: [{ kind: "REVIEW_APPROVED", count: 1 }],
			},
		],
		nextCursor: cursor,
	};
}

function earlierWork(answer: () => Response) {
	const read: HttpResponseResolver = ({ request }) =>
		new URL(request.url).searchParams.has("cursor")
			? answer()
			: HttpResponse.json(publicWork("Latest public work", "earlier"));
	return http.get("*/public/workspaces/:slug/activity/people/:login/work", read);
}

function publishPerson(reads: URL[] = [], workReads: URL[] = []) {
	server.use(
		http.get("*/public/workspaces/:slug/activity/people/:login", ({ request, params }) => {
			reads.push(new URL(request.url));
			return HttpResponse.json(personDetail(String(params.login)));
		}),
		http.get("*/public/workspaces/:slug/activity/people/:login/work", ({ request }) => {
			workReads.push(new URL(request.url));
			return HttpResponse.json(publicWork());
		}),
	);
}

function publish(page: Wire<PublicActivity> = publicActivity(), reads: URL[] = []) {
	server.use(
		http.get("*/public/workspaces/:slug/activity", ({ request }) => {
			reads.push(new URL(request.url));
			return HttpResponse.json(page);
		}),
	);
}

const githubAlias = `public:${"a".repeat(64)}`;
const gitlabAlias = `public:${"b".repeat(64)}`;

function publishTools(sharedHost = false) {
	const reads: string[][] = [];
	const tools = [
		{
			provider: sharedHost ? "GITLAB" : "GITHUB",
			host: sharedHost ? "gitlab.test" : "github.com",
			sourceKey: githubAlias,
		},
		{ provider: "GITLAB", host: "gitlab.test", sourceKey: gitlabAlias },
	];
	const repositories = tools.map((origin) => ({
		key: "acme/api",
		reference: exampleWireReference({
			...origin,
			kind: "scm.repository",
			id: "acme/api",
			path: "acme/api",
		}),
	}));
	server.use(
		unauthenticatedUser,
		http.get("*/public/workspaces/:slug/activity", ({ request }) => {
			const repo = new URL(request.url).searchParams.getAll("repo");
			reads.push(repo);
			const people = tools
				.filter(({ sourceKey }) => repo.length === 0 || repo.includes(`source:${sourceKey}`))
				.map((origin) => ({
					...person("ada", "Ada Lovelace"),
					reference: exampleWireReference({
						...origin,
						kind: "person",
						id: "ada",
						title: "Ada Lovelace",
					}),
				}));
			return HttpResponse.json(publicActivity({ repositories, people }));
		}),
	);
	return reads;
}

/** The people table's names in the order it shows them. */
function names(): string[] {
	return within(screen.getByRole("table", { name: "People" }))
		.getAllByRole("link")
		.map((link) => within(link).getByText(/^(?:Ada Lovelace|Bob Brenner)$/u).textContent);
}

const answerPersonDetail = () => HttpResponse.json(personDetail());
const workResponse: () => Response = () =>
	HttpResponse.json(publicWork("Previously published work"));

describe("the address of a workspace", () => {
	it("shows a signed-out visitor the public activity page of a workspace that publishes", async () => {
		server.use(unauthenticatedUser);
		publish();
		const { router } = renderRouteAtWithRouter("/w/acme");

		await screen.findByRole("heading", { name: "Acme activity" }, ROUTE_RENDER_WAIT);
		expect(names()).toStrictEqual(["Bob Brenner", "Ada Lovelace"]);
		within(screen.getByRole("main")).getByRole("button", { name: "Sign in" });
		expect(router.state.location.pathname).toBe("/w/acme");
	});

	// The server answers an unknown, a private and a switched-off workspace alike, so the page
	// has one way to learn that nothing is published: a not-found.
	it("sends a signed-out visitor of a workspace that publishes nothing to sign in, keeping the search", async () => {
		server.use(unauthenticatedUser);
		const { router } = renderRouteAtWithRouter("/w/private?range=1y");

		await waitFor(() => expect(router.state.location.pathname).toBe("/login"), ROUTE_RENDER_WAIT);
		expect(router.state.location.search.returnTo).toBe("/w/private?range=1y");
	});

	it("shows the error page, not a visitor's page, when the server cannot answer the identity", async () => {
		server.use(http.get("*/user", () => new HttpResponse(null, { status: 503 })));
		publish();
		const { router } = renderRouteAtWithRouter("/w/acme");

		await waitFor(
			() => expect(router.state.matches.some((match) => match.status === "error")).toBe(true),
			ROUTE_RENDER_WAIT,
		);
		expect(screen.queryByRole("heading", { name: "Acme activity" })).toBeNull();
		expect(screen.queryByRole("button", { name: "Sign in" })).toBeNull();
		expect(router.state.location.pathname).toBe("/w/acme");
	});

	it("shows all published tools without pinning one and scopes each person's links and reads", async () => {
		const reads = publishTools();
		const detailReads: URL[] = [];
		const workReads: URL[] = [];
		publishPerson(detailReads, workReads);
		const { router } = renderRouteAtWithRouter("/w/acme?range=30d");
		const links = await screen.findAllByRole("link", { name: /Ada Lovelace/u }, ROUTE_RENDER_WAIT);
		expect(router.state.location.href).toBe("/w/acme?range=30d");
		expect(reads).toStrictEqual([[]]);
		expect(
			links.map((link) => {
				assert.instanceOf(link, HTMLAnchorElement);
				return new URL(link.href).searchParams.get("personSource");
			}),
		).toStrictEqual([githubAlias, gitlabAlias]);
		const link = links[0];
		assert.isDefined(link);
		await userEvent.click(link);
		await waitFor(() => expect(workReads).toHaveLength(1));
		expect(detailReads[0]?.searchParams.getAll("repo")).toStrictEqual([`source:${githubAlias}`]);
		expect(workReads[0]?.searchParams.getAll("repo")).toStrictEqual([`source:${githubAlias}`]);
	});

	it("filters public activity by tool and clears the filter without changing the period", async () => {
		const user = userEvent.setup();
		publishTools();
		const { router } = renderRouteAtWithRouter("/w/acme?range=30d");
		await user.click(await screen.findByRole("combobox", { name: "Tool" }, ROUTE_RENDER_WAIT));
		await user.click(await screen.findByRole("option", { name: /GitLab/u }));
		await screen.findByRole("button", { name: "Reset" });
		expect(router.state.location.search.repo).toBe(`source:${gitlabAlias}`);
		expect(screen.queryByRole("columnheader", { name: /pull requests/iu })).toBeNull();
		await user.click(screen.getByRole("button", { name: "Reset" }));
		await screen.findByRole("heading", { name: "GitHub" });
		expect(router.state.location.href).toBe("/w/acme?range=30d");
	});

	it("resolves an old host link to the unique published alias without dropping the project", async () => {
		const reads = publishTools();
		const { router } = renderRouteAtWithRouter(
			"/w/acme?repo=source:public:GITLAB:gitlab.test&repo=acme/api",
		);
		await screen.findByRole("columnheader", { name: /merge requests/iu }, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("columnheader", { name: /pull requests/iu })).toBeNull();
		expect(router.state.location.search.repo).toStrictEqual([`source:${gitlabAlias}`, "acme/api"]);
		expect(reads).toStrictEqual([[], [`source:${gitlabAlias}`, "acme/api"]]);
	});

	it.each([
		"detail=person:ada",
		"repo=acme/api&detail=person:ada",
		"personSource=missing&detail=person:ada",
	])("does not choose a tool for an ambiguous public link (%s)", async (search) => {
		publishTools();
		const detailReads: URL[] = [];
		const workReads: URL[] = [];
		publishPerson(detailReads, workReads);
		renderRouteAtWithRouter(`/w/acme?${search}`);
		await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
		expect(detailReads).toHaveLength(0);
		expect(workReads).toHaveLength(0);
	});

	it("refuses a legacy public host link when two connections share that host", async () => {
		const reads = publishTools(true);
		const detailReads: URL[] = [];
		const workReads: URL[] = [];
		publishPerson(detailReads, workReads);
		renderRouteAtWithRouter("/w/acme?repo=source:public:GITLAB:gitlab.test&detail=person:ada");
		await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
		expect(reads).toStrictEqual([[]]);
		expect(detailReads).toHaveLength(0);
		expect(workReads).toHaveLength(0);
	});

	it("never retries a removed source against a different public connection", async () => {
		const reads: URL[] = [];
		server.use(unauthenticatedUser);
		publish(publicActivity(), reads);
		server.use(
			http.get(
				"*/public/workspaces/:slug/activity",
				() => HttpResponse.json({ status: 404 }, { status: 404 }),
				{ once: true },
			),
		);
		renderRouteAtWithRouter(
			"/w/acme?repo=source:public:GITLAB:gitlab.test&repo=acme/api&detail=person:ada",
		);
		await screen.findByRole("heading", { name: "We could not find this page" }, ROUTE_RENDER_WAIT);
		expect(reads).toHaveLength(0);
		expect(screen.queryByText("Ada Lovelace")).toBeNull();
	});

	it("keeps the exact source and its project on a shared host when a member opens the link", async () => {
		const peerId = `public:${"b".repeat(64)}`;
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([
					workspaceListItem("acme", {
						activitySources: [
							exampleReference({
								provider: "GITLAB",
								kind: "tool",
								id: `public:${"a".repeat(64)}`,
								sourceKey: "17",
								host: "gitlab.test",
							}),
							exampleReference({
								provider: "GITLAB",
								kind: "tool",
								id: peerId,
								sourceKey: "18",
								host: "gitlab.test",
							}),
						],
					}),
				]),
			),
		);
		const { router } = renderRouteAtWithRouter(`/w/acme?repo=source:${peerId}&repo=acme/api`);
		await waitFor(
			() => expect(router.state.location.pathname).toBe("/w/acme/work"),
			ROUTE_RENDER_WAIT,
		);
		expect(router.state.location.search).toMatchObject({
			source: "18",
			view: "workspace",
			repo: "acme/api",
		});
	});

	it("keeps a public source and its project when a member opens the link", async () => {
		server.use(
			http.get("*/workspaces", () =>
				HttpResponse.json([
					workspaceListItem("acme", {
						activitySources: [
							exampleReference({
								provider: "GITLAB",
								kind: "site",
								id: "1",
								sourceKey: "17",
								host: "other.test",
							}),
							exampleReference({
								provider: "GITLAB",
								kind: "site",
								id: "2",
								sourceKey: "18",
								host: "gitlab.test",
							}),
						],
					}),
				]),
			),
		);
		const { router } = renderRouteAtWithRouter(
			"/w/acme?repo=source:public:GITLAB:gitlab.test&repo=acme/api",
		);
		await waitFor(
			() => expect(router.state.location.pathname).toBe("/w/acme/work"),
			ROUTE_RENDER_WAIT,
		);
		expect(router.state.location.search).toMatchObject({
			source: "18",
			view: "workspace",
			repo: "acme/api",
		});
	});

	it("drops a repository the workspace no longer lists, rather than treating the page as private", async () => {
		server.use(unauthenticatedUser);
		publish();
		// Added last, so it answers first: the read with the repository fails once.
		server.use(
			http.get(
				"*/public/workspaces/:slug/activity",
				() => HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
				{ once: true },
			),
		);
		const { router } = renderRouteAtWithRouter("/w/acme?repo=acme/gone&sort=reviews");

		await screen.findByRole("heading", { name: "Acme activity" }, ROUTE_RENDER_WAIT);
		expect(router.state.location.href).toBe("/w/acme?sort=reviews");
	});

	it("reads the period, repositories and order from the address, and writes them back readable", async () => {
		const user = userEvent.setup();
		const reads: URL[] = [];
		server.use(unauthenticatedUser);
		publish(publicActivity(), reads);
		const { router } = renderRouteAtWithRouter("/w/acme?range=1y&repo=acme/api&sort=name");

		await screen.findByRole("heading", { name: "Acme activity" }, ROUTE_RENDER_WAIT);
		expect(names()).toStrictEqual(["Ada Lovelace", "Bob Brenner"]);
		expect(reads.at(-1)?.searchParams.get("range")).toBe("1y");
		expect(reads.at(-1)?.searchParams.getAll("repo")).toStrictEqual(["acme/api"]);

		await user.click(screen.getByRole("button", { name: /contributions/iu }));
		await waitFor(() => expect(router.state.location.search.sort).toBeUndefined());
		await user.click(screen.getByRole("radio", { name: "30 days" }));
		await waitFor(() => expect(router.state.location.search.range).toBe("30d"));
		expect(router.state.location.href).toBe("/w/acme?range=30d&repo=acme/api");
		await waitFor(() => expect(reads.at(-1)?.searchParams.get("range")).toBe("30d"));
	});

	it("offers a retry when the page could not be read", async () => {
		const user = userEvent.setup();
		server.use(unauthenticatedUser);
		publish();
		// Added last, so it answers first: the page fails once and then reads.
		server.use(
			http.get("*/public/workspaces/:slug/activity", () => HttpResponse.error(), { once: true }),
		);
		renderRouteAtWithRouter("/w/acme");

		await screen.findByText("We could not load people", undefined, ROUTE_RENDER_WAIT);
		screen.getByRole("heading", { name: "Public activity" });
		expect(screen.queryByRole("table", { name: "People" })).toBeNull();
		await user.click(screen.getByRole("button", { name: /Retry/u }));
		await screen.findByRole("heading", { name: "Acme activity" });
		expect(names()).toHaveLength(2);
	});

	it("keeps the public person drawer Retry focused while its parent page loads again", async () => {
		const user = userEvent.setup();
		const parentRetry = deferred<Response>();
		const detailReads: URL[] = [];
		const workReads: URL[] = [];
		let parentReads = 0;
		server.use(unauthenticatedUser);
		publishPerson(detailReads, workReads);
		// The first read fails; the retry is held until the test answers it.
		server.use(
			http.get(
				"*/public/workspaces/:slug/activity",
				() => {
					parentReads += 1;
					return HttpResponse.json({ status: 503, title: "Service unavailable" }, { status: 503 });
				},
				{ once: true },
			),
			http.get("*/public/workspaces/:slug/activity", async () => {
				parentReads += 1;
				return parentRetry.promise;
			}),
		);
		const address = "/w/acme?range=30d&repo=acme/api&sort=name&detail=person:ada";
		const { router } = renderRouteAtWithRouter(address);
		try {
			const panel = await screen.findByRole("dialog", { name: "Person" }, ROUTE_RENDER_WAIT);
			await waitFor(() => expect(router.state.isLoading).toBe(false));
			expect(parentReads).toBe(1);
			expect(detailReads).toHaveLength(0);
			expect(workReads).toHaveLength(0);
			await within(panel).findAllByText("We could not load this person’s activity");
			expect(within(panel).queryByText("Loading this person’s activity…")).toBeNull();
			expect(within(panel).queryByText("Loading activity…")).toBeNull();
			const [retry] = within(panel).getAllByRole("button", { name: "Retry" });
			assert(retry);
			await expectPendingRetry(retry, () => parentReads, user);
			expect(detailReads).toHaveLength(0);
			expect(workReads).toHaveLength(0);
			parentRetry.resolve(HttpResponse.json(publicActivity()));
			await screen.findByRole("dialog", { name: /Ada Lovelace/u }, ROUTE_RENDER_WAIT);
			await screen.findByRole("link", { name: /Public work/u }, ROUTE_RENDER_WAIT);
			expect(detailReads).toHaveLength(1);
			expect(workReads).toHaveLength(1);
			expect(router.state.location.href).toBe(address);
		} finally {
			parentRetry.resolve(HttpResponse.json(publicActivity()));
		}
	});

	it("offers the same retry on a direct category level when its parent page cannot be reached", async () => {
		const user = userEvent.setup();
		const detailReads: URL[] = [];
		const workReads: URL[] = [];
		server.use(unauthenticatedUser);
		publishPerson(detailReads, workReads);
		publish();
		// Added last, so it answers first: the page fails once on the network and then reads.
		server.use(
			http.get("*/public/workspaces/:slug/activity", () => HttpResponse.error(), { once: true }),
		);
		const address = "/w/acme?range=30d&repo=acme/api&detail=person:ada&detail=activity:reviews";
		const { router } = renderRouteAtWithRouter(address);

		const level = await screen.findByRole("dialog", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		await within(level).findByText("We could not load activity", undefined, ROUTE_RENDER_WAIT);
		expect(within(level).queryByText("Loading activity…")).toBeNull();
		expect(detailReads).toHaveLength(0);
		expect(workReads).toHaveLength(0);
		const [retry] = within(level).getAllByRole("button", { name: "Retry" });
		assert(retry);
		await user.click(retry);

		// The person level under it shows the same link; UI SDK leaves a covered level inert, not hidden.
		const reloaded = await screen.findByRole("dialog", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		await within(reloaded).findByRole("link", { name: /Public work/u }, ROUTE_RENDER_WAIT);
		expect(workReads.some((url) => url.searchParams.getAll("kinds").length > 0)).toBe(true);
		expect(router.state.location.href).toBe(address);
	});

	it("says a direct person level is refused, and keeps it refused after a later network failure", async () => {
		const detailReads: URL[] = [];
		const workReads: URL[] = [];
		server.use(unauthenticatedUser);
		publish();
		publishPerson(detailReads, workReads);
		const { router } = renderRouteAtWithRouter("/w/acme?detail=person:ada");
		await screen.findByRole("dialog", { name: /Ada Lovelace/u }, ROUTE_RENDER_WAIT);
		await screen.findByRole("link", { name: /Public work/u }, ROUTE_RENDER_WAIT);
		const reads = [detailReads.length, workReads.length];

		server.use(
			http.get("*/public/workspaces/:slug/activity", () =>
				HttpResponse.json({ status: 403 }, { status: 403 }),
			),
		);
		await act(async () => {
			await router.invalidate();
		});
		const refused = await screen.findByRole("dialog", { name: "Person" }, ROUTE_RENDER_WAIT);
		await within(refused).findAllByText("You do not have access to this person’s activity");
		expect(within(refused).queryByRole("button", { name: "Retry" })).toBeNull();
		expect(screen.queryByText("Ada Lovelace")).toBeNull();
		expect(screen.queryByRole("link", { name: /Ada Lovelace.*GitHub/u })).toBeNull();
		expect(screen.queryByRole("link", { name: /Public work/u })).toBeNull();

		server.use(http.get("*/public/workspaces/:slug/activity", () => HttpResponse.error()));
		await act(async () => {
			await router.invalidate();
		});
		const failed = await screen.findByRole("dialog", { name: "Person" }, ROUTE_RENDER_WAIT);
		await within(failed).findAllByText("We could not load this person’s activity");
		expect(screen.queryByText("Ada Lovelace")).toBeNull();
		expect(screen.queryByRole("link", { name: /Public work/u })).toBeNull();
		expect([detailReads.length, workReads.length]).toStrictEqual(reads);
	});

	it("sends a direct person address of a workspace that publishes nothing to sign in, reading no person", async () => {
		const detailReads: URL[] = [];
		const workReads: URL[] = [];
		server.use(unauthenticatedUser);
		publishPerson(detailReads, workReads);
		const { router } = renderRouteAtWithRouter("/w/private?detail=person:ada");

		await waitFor(() => expect(router.state.location.pathname).toBe("/login"), ROUTE_RENDER_WAIT);
		expect(router.state.location.search.returnTo).toBe("/w/private?detail=person:ada");
		expect(screen.queryByRole("dialog")).toBeNull();
		expect(detailReads).toHaveLength(0);
		expect(workReads).toHaveLength(0);
	});

	// The router's own delays decide this: nothing for a read under a second, then the page's shape.
	it("shows the page's shape while a slow first read is out, then the page", async () => {
		const response = deferred<Response>();
		server.use(
			unauthenticatedUser,
			http.get("*/public/workspaces/:slug/activity", async () => response.promise),
		);
		renderRouteAtWithRouter("/w/acme");

		await screen.findByText("Loading public activity", undefined, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("heading", { name: "Acme activity" })).toBeNull();
		expect(screen.queryByRole("table", { name: "People" })).toBeNull();
		response.resolve(HttpResponse.json(publicActivity()));

		await screen.findByRole("heading", { name: "Acme activity" }, ROUTE_RENDER_WAIT);
		expect(screen.queryByText("Loading public activity")).toBeNull();
		expect(names()).toStrictEqual(["Bob Brenner", "Ada Lovelace"]);
	});

	it("shows a page that reads quickly without the loading shape in between", async () => {
		const loadingShown: boolean[] = [];
		const observer = new MutationObserver(() => {
			loadingShown.push(document.body.textContent.includes("Loading public activity"));
		});
		observer.observe(document.body, { childList: true, subtree: true });
		server.use(unauthenticatedUser);
		publish();
		renderRouteAtWithRouter("/w/acme");

		await screen.findByRole("heading", { name: "Acme activity" }, ROUTE_RENDER_WAIT);
		observer.disconnect();
		expect(loadingShown).not.toContain(true);
	});

	it("reads the selected public person and work independently, and returns to the same filters", async () => {
		const user = userEvent.setup();
		const reads: URL[] = [];
		const detailReads: URL[] = [];
		const workReads: URL[] = [];
		publishPerson(detailReads, workReads);
		server.use(unauthenticatedUser);
		publish(publicActivity(), reads);
		const address = "/w/acme?range=30d&repo=acme/api&sort=name";
		const { router } = renderRouteAtWithRouter(address);
		await screen.findByRole("heading", { name: "Acme activity" }, ROUTE_RENDER_WAIT);

		await user.click(screen.getByRole("link", { name: /Ada Lovelace/u }));
		const panel = await screen.findByRole("dialog", { name: /Ada Lovelace/u }, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(router.state.location.search.detail).toBe("person:ada"));
		const totals = await within(panel).findByRole(
			"list",
			{ name: "Published totals" },
			ROUTE_RENDER_WAIT,
		);
		const contributions = within(totals)
			.getAllByRole("listitem")
			.find((tile) => within(tile).queryByText("Contributions") !== null);
		assert(contributions);
		expect(
			within(contributions).getByText(/^\d+$/u, { ignore: "[aria-hidden] *" }).textContent,
		).toBe("5");
		expect(within(panel).queryByRole("table", { name: "Contributions by week" })).toBeNull();
		await user.click(within(panel).getByRole("button", { name: "Show weekly contributions" }));
		const weeks = within(panel).getByRole("table", { name: "Contributions by week" });
		expect(within(weeks).getByRole("cell", { name: "5" }).textContent).toBe("5");
		expect(
			within(panel)
				.getByRole("link", { name: /Ada Lovelace.*GitHub/u })
				.getAttribute("href"),
		).toBe("https://github.com/ada");
		expect(reads).toHaveLength(1);
		expect(detailReads).toHaveLength(1);
		expect(workReads).toHaveLength(1);
		expect(detailReads[0]?.searchParams.get("range")).toBe("30d");
		expect(workReads[0]?.searchParams.getAll("repo")).toStrictEqual(["acme/api"]);

		await act(async () => router.history.back());
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		expect(router.state.location.href).toBe(address);
		expect(reads).toHaveLength(1);
	});

	it("loads a direct person URL without a page row while its work read proceeds independently", async () => {
		const held = deferred<Response>();
		let workReads = 0;
		server.use(unauthenticatedUser);
		publish(publicActivity({ people: [] }));
		server.use(
			http.get("*/public/workspaces/:slug/activity/people/:login", async () => held.promise),
			http.get("*/public/workspaces/:slug/activity/people/:login/work", () => {
				workReads += 1;
				return HttpResponse.json(publicWork("Independent public work"));
			}),
		);
		renderRouteAtWithRouter("/w/acme?detail=person:ada");
		await waitFor(() => expect(workReads).toBe(1), ROUTE_RENDER_WAIT);
		const pending = await screen.findByRole(
			"dialog",
			{ name: /Loading person/u },
			ROUTE_RENDER_WAIT,
		);
		await within(pending).findByText("Loading this person’s activity…");
		expect(within(pending).queryByRole("link", { name: /Ada Lovelace.*GitHub/u })).toBeNull();
		held.resolve(HttpResponse.json(personDetail()));
		await screen.findByRole("dialog", { name: /Ada Lovelace/u }, ROUTE_RENDER_WAIT);
		await screen.findByRole("table", { name: "Repositories" }, ROUTE_RENDER_WAIT);
		await screen.findByRole("link", { name: /Independent public work/u }, ROUTE_RENDER_WAIT);
	});

	it("opens the selected person's review timeline with its actual public kinds and preserves navigation filters", async () => {
		const user = userEvent.setup();
		const workReads: URL[] = [];
		server.use(unauthenticatedUser);
		publish();
		publishPerson([], workReads);
		const address = "/w/acme?range=30d&repo=acme/api&detail=person:ada";
		const { router } = renderRouteAtWithRouter(address);
		const parent = await screen.findByRole("dialog", { name: /Ada Lovelace/u }, ROUTE_RENDER_WAIT);
		const totals = await within(parent).findByRole(
			"list",
			{ name: "Published totals" },
			ROUTE_RENDER_WAIT,
		);
		await user.click(within(totals).getByRole("link", { name: /^Reviews/u }));
		await screen.findByRole("dialog", { name: "Reviews" }, ROUTE_RENDER_WAIT);
		await waitFor(() =>
			expect(workReads.some((url) => url.searchParams.getAll("kinds").length > 0)).toBe(true),
		);
		const selected = workReads.find((url) => url.searchParams.getAll("kinds").length > 0);
		expect(selected?.pathname).toContain("/people/ada/work");
		expect(selected?.searchParams.getAll("kinds")).toStrictEqual([
			"REVIEW_APPROVED",
			"REVIEW_CHANGES_REQUESTED",
			"REVIEW_COMMENTED",
		]);
		expect(selected?.searchParams.getAll("repo")).toStrictEqual(["acme/api"]);
		await user.keyboard("{Escape}");
		await waitFor(() => expect(screen.queryByRole("dialog", { name: "Reviews" })).toBeNull());
		expect(router.state.location.search.detail).toBe("person:ada");
		await user.click(
			within(screen.getByRole("dialog", { name: /Ada Lovelace/u })).getByRole("button", {
				name: /^Close$/u,
			}),
		);
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		expect(router.state.location.search.repo).toBe("acme/api");
		expect(router.state.location.search.range).toBe("30d");
	});

	it("keeps earlier public activity pending while its first retry waits for the tab", async () => {
		vi.stubGlobal("IntersectionObserver", ObserverStub);
		const nextAnswer = vi
			.fn<() => Response>()
			.mockReturnValueOnce(HttpResponse.json({ status: 503 }, { status: 503 }))
			.mockReturnValueOnce(HttpResponse.json({ content: [] }));
		server.use(unauthenticatedUser);
		publish();
		publishPerson();
		server.use(earlierWork(nextAnswer));
		const queryClient = testQueryClient({ retry: 1 });
		renderRouteAtWithRouter("/w/acme?detail=person:ada", queryClient);
		const more = await screen.findByRole(
			"button",
			{ name: "Show earlier activity" },
			ROUTE_RENDER_WAIT,
		);
		const workKey = getPublicActivityPersonWorkInfiniteQueryKey({
			path: { slug: "acme", login: "ada" },
			query: { range: "90d", size: 30 },
		});
		const user = userEvent.setup();
		more.focus();
		act(() => focusManager.setFocused(false));
		try {
			await user.keyboard("{Enter}");
			await waitFor(() => {
				expect(queryClient.getQueryState(workKey)?.fetchStatus).toBe("paused");
				expect(queryClient.getQueryState(workKey)?.fetchFailureCount).toBe(1);
			});
			expect(screen.getByRole("button", { name: "Loading…" })).toBe(more);
			expect(document.activeElement).toBe(more);
			expect(more.getAttribute("aria-disabled")).toBe("true");
			expect(nextAnswer).toHaveBeenCalledExactlyOnceWith();
		} finally {
			act(() => focusManager.setFocused(true));
			await waitFor(() => expect(more.isConnected).toBe(false));
			act(() => focusManager.setFocused(undefined));
		}
		expect(nextAnswer).toHaveBeenCalledTimes(2);
		screen.getByRole("link", { name: /Latest public work/u });
	});

	it("does not restore denied person data or old work after a later network failure", async () => {
		let detailResponse: () => Response = answerPersonDetail;
		server.use(unauthenticatedUser);
		publish();
		server.use(
			http.get("*/public/workspaces/:slug/activity/people/:login", () => detailResponse()),
			http.get("*/public/workspaces/:slug/activity/people/:login/work", () => workResponse()),
		);
		const { queryClient, router } = renderRouteAtWithRouter("/w/acme?detail=person:ada");
		await screen.findByRole("link", { name: /Previously published work/u }, ROUTE_RENDER_WAIT);
		const detailKey = getPublicActivityPersonQueryKey({
			path: { slug: "acme", login: "ada" },
			query: { range: "90d" },
		});
		const workKey = getPublicActivityPersonWorkInfiniteQueryKey({
			path: { slug: "acme", login: "ada" },
			query: { range: "90d", size: 30 },
		});
		detailResponse = () => HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 });
		await act(async () => {
			await queryClient.invalidateQueries({ queryKey: detailKey, exact: true });
		});
		await screen.findAllByText("We could not find this person’s activity", {}, ROUTE_RENDER_WAIT);
		await waitFor(() => expect(queryClient.getQueryData(detailKey)).toBeUndefined());
		await waitFor(() => expect(queryClient.getQueryData(workKey)).toBeDefined());
		expect(screen.queryByRole("link", { name: /Previously published work/u })).toBeNull();
		expect(screen.queryByRole("link", { name: /Ada Lovelace.*GitHub/u })).toBeNull();
		detailResponse = () => HttpResponse.error();
		await act(async () => {
			await queryClient.invalidateQueries({ queryKey: detailKey, exact: true });
		});
		await screen.findByText("We could not load this person’s activity", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("link", { name: /Previously published work/u })).toBeNull();
		expect(screen.queryByRole("link", { name: /Ada Lovelace.*GitHub/u })).toBeNull();
		await act(async () => {
			await router.navigate({
				to: "/w/$workspaceSlug",
				params: { workspaceSlug: "acme" },
				search: {},
			});
		});
		await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
		await act(async () => {
			await router.navigate({
				to: "/w/$workspaceSlug",
				params: { workspaceSlug: "acme" },
				search: { detail: ["person:ada"] },
			});
		});
		await screen.findByText("We could not load this person’s activity", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("link", { name: /Previously published work/u })).toBeNull();
	});
});

/** The robots tags the page asks for once its route has loaded. */
async function robotsAt(url: string) {
	const router = createRouter({
		...ROUTER_SEARCH,
		routeTree,
		history: createMemoryHistory({ initialEntries: [url] }),
		context: { queryClient: testQueryClient(), auth: undefined },
	});
	await router.load();
	return router.state.matches
		.flatMap(({ meta }) => meta ?? [])
		.filter((tag) => tag?.name === "robots");
}

describe("search engines", () => {
	it("are asked to stay away unless the workspace allows them", async () => {
		server.use(unauthenticatedUser);
		publish();

		await expect(robotsAt("/w/acme")).resolves.toStrictEqual([
			{ name: "robots", content: "noindex" },
		]);
	});

	it("stay away from a page that did not load", async () => {
		server.use(unauthenticatedUser);
		server.use(http.get("*/public/workspaces/:slug/activity", () => HttpResponse.error()));

		await expect(robotsAt("/w/acme")).resolves.toStrictEqual([
			{ name: "robots", content: "noindex" },
		]);
	});

	it("stay away from the sign-in page that a workspace without a public page leads to", async () => {
		server.use(unauthenticatedUser);
		const { router } = renderRouteAtWithRouter("/w/private");

		await waitFor(() => {
			const page = router.state.matches.at(-1);
			expect(page?.routeId).toBe("/login");
			expect(page?.meta).toContainEqual({ name: "robots", content: "noindex" });
		}, ROUTE_RENDER_WAIT);
	});

	it("may list the page when the workspace allows them", async () => {
		server.use(unauthenticatedUser);
		publish(publicActivity({ allowSearchEngines: true }));

		await expect(robotsAt("/w/acme")).resolves.toStrictEqual([]);
	});
});

describe("refreshing public activity", () => {
	it("keeps the active range through a failed refresh and disables Retry while it reloads", async () => {
		server.use(unauthenticatedUser);
		publish();
		const { router } = renderRouteAtWithRouter("/w/acme?sort=name");
		await screen.findByRole("heading", { name: "Acme activity" }, ROUTE_RENDER_WAIT);
		server.use(http.get("*/public/workspaces/:slug/activity", () => HttpResponse.error()));
		await act(async () => {
			await router.invalidate();
		});
		expect(names()).toStrictEqual(["Ada Lovelace", "Bob Brenner"]);
		screen.getByText("We could not refresh activity");

		const next = deferred<Wire<PublicActivity>>();
		server.use(
			http.get("*/public/workspaces/:slug/activity", async () =>
				HttpResponse.json(await next.promise),
			),
		);
		await userEvent.setup().click(screen.getByRole("button", { name: "Retry" }));
		await waitFor(() =>
			expect(screen.getByRole("button", { name: "Retrying…" }).getAttribute("aria-disabled")).toBe(
				"true",
			),
		);
		expect(names()).toStrictEqual(["Ada Lovelace", "Bob Brenner"]);
		await act(async () => {
			next.resolve(publicActivity({ people: [person("bob", "Bob Brenner")] }));
		});
		await waitFor(() => expect(screen.queryByText("We could not refresh activity")).toBeNull());
		expect(names()).toStrictEqual(["Bob Brenner"]);
	});

	it.each([429, 503])("retains the active figures on a retryable %s refresh", async (status) => {
		server.use(unauthenticatedUser);
		publish();
		const { router } = renderRouteAtWithRouter("/w/acme?sort=name");
		await screen.findByRole("heading", { name: "Acme activity" }, ROUTE_RENDER_WAIT);
		server.use(
			http.get("*/public/workspaces/:slug/activity", () =>
				HttpResponse.json({ status }, { status }),
			),
		);
		await act(async () => {
			await router.invalidate();
		});
		expect(names()).toStrictEqual(["Ada Lovelace", "Bob Brenner"]);
		screen.getByText("We could not refresh activity");
	});

	it.each([401, 403])(
		"does not restore pre-refusal figures after %s and a later network failure",
		async (status) => {
			server.use(unauthenticatedUser);
			publish();
			const { router } = renderRouteAtWithRouter("/w/acme");
			await screen.findByRole("heading", { name: "Acme activity" }, ROUTE_RENDER_WAIT);
			server.use(
				http.get("*/public/workspaces/:slug/activity", () =>
					HttpResponse.json({ status }, { status }),
				),
			);
			await act(async () => {
				await router.invalidate();
			});
			expect(screen.queryByRole("heading", { name: "Acme activity" })).toBeNull();
			server.use(http.get("*/public/workspaces/:slug/activity", () => HttpResponse.error()));
			await act(async () => {
				await router.invalidate();
			});
			expect(screen.queryByRole("heading", { name: "Acme activity" })).toBeNull();
			expect(screen.queryByText("Ada Lovelace")).toBeNull();
		},
	);

	it("redirects on publication removal instead of retaining its earlier figures", async () => {
		server.use(unauthenticatedUser);
		publish();
		const { router } = renderRouteAtWithRouter("/w/acme");
		await screen.findByRole("heading", { name: "Acme activity" }, ROUTE_RENDER_WAIT);
		server.use(
			http.get("*/public/workspaces/:slug/activity", () =>
				HttpResponse.json({ status: 404 }, { status: 404 }),
			),
		);
		await act(async () => {
			await router.invalidate();
		});
		await waitFor(() => expect(router.state.location.pathname).toBe("/login"));
		expect(screen.queryByText("Ada Lovelace")).toBeNull();
	});

	it.each([{ range: "30d" as const }, { repo: ["acme/api"] }])(
		"does not borrow a displayed range for another failed scope %j",
		async (search) => {
			server.use(unauthenticatedUser);
			publish();
			const { router } = renderRouteAtWithRouter("/w/acme");
			await screen.findByRole("heading", { name: "Acme activity" }, ROUTE_RENDER_WAIT);
			server.use(http.get("*/public/workspaces/:slug/activity", () => HttpResponse.error()));
			await act(async () => {
				await router.navigate({
					to: "/w/$workspaceSlug",
					params: { workspaceSlug: "acme" },
					search,
				});
			});
			expect(screen.queryByRole("heading", { name: "Acme activity" })).toBeNull();
			expect(screen.queryByText("Ada Lovelace")).toBeNull();
		},
	);

	it("does not reuse a cached workspace on a failed return from another workspace", async () => {
		server.use(unauthenticatedUser);
		publish();
		const { router } = renderRouteAtWithRouter("/w/acme");
		await screen.findByRole("heading", { name: "Acme activity" }, ROUTE_RENDER_WAIT);
		publish(
			publicActivity({ workspaceName: "Other", people: [person("other", "Other Developer")] }),
		);
		await act(async () => {
			await router.navigate({ to: "/w/$workspaceSlug", params: { workspaceSlug: "other" } });
		});
		await screen.findByRole("heading", { name: "Other activity" });
		server.use(http.get("*/public/workspaces/:slug/activity", () => HttpResponse.error()));
		await act(async () => {
			await router.navigate({ to: "/w/$workspaceSlug", params: { workspaceSlug: "acme" } });
		});
		expect(screen.queryByRole("heading", { name: "Acme activity" })).toBeNull();
		expect(screen.queryByText("Ada Lovelace")).toBeNull();
		expect(screen.queryByText("Other Developer")).toBeNull();
	});
});

/** The page, the person's own workspace, and every read of the public activity notice's state. */
function visit() {
	const requests: URL[] = [];
	const asked: URL[] = [];
	server.use(
		http.get("*/public/workspaces/:slug/activity", ({ request }) => {
			requests.push(new URL(request.url));
			return HttpResponse.json(publicActivity());
		}),
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("other")])),
		http.get("*/workspaces/other/members/me", () => HttpResponse.json(ownMembership("MEMBER"))),
		http.get("*/user/public-activity/workspaces/acme/onboarding", ({ request }) => {
			asked.push(new URL(request.url));
			return HttpResponse.json({ seen: false, visible: false });
		}),
	);
	return { requests, asked };
}

const NOTICE = { name: "Acme has a public activity page" };

describe("a signed-in person who is not a member", () => {
	it("keeps Retry focused while public activity reloads and updates the page metadata", async () => {
		visit();
		const user = userEvent.setup();
		const read = holdReadRetry("*/public/workspaces/acme/activity", () =>
			HttpResponse.json(publicActivity({ allowSearchEngines: true })),
		);
		const { router } = renderRouteAtWithRouter("/w/acme");
		const retry = await screen.findByRole("button", { name: "Retry" }, ROUTE_RENDER_WAIT);
		const routeLoads = vi.fn();
		const unsubscribe = router.subscribe("onBeforeLoad", routeLoads);
		try {
			expect(document.title).toBe("Public activity · Hephaestus");
			expect(document.querySelector('meta[name="robots"][content="noindex"]')).not.toBeNull();
			await expectPendingRetry(retry, read.readCount, user, () => {
				act(() => {
					retry.click();
					retry.click();
				});
			});
			expect(routeLoads).toHaveBeenCalledOnce();
		} finally {
			unsubscribe();
			read.finish();
		}
		await screen.findByRole("heading", { name: "Acme activity" });
		expect(document.title).toBe("Acme activity · Hephaestus");
		expect(document.querySelector('meta[name="robots"][content="noindex"]')).toBeNull();
	});

	it("sees the page without the notice, which only a member can answer", async () => {
		const { asked } = visit();
		const { router } = renderRouteAtWithRouter("/w/acme");

		await screen.findByRole("heading", { name: "Acme activity" }, ROUTE_RENDER_WAIT);
		expect(router.state.location.pathname).toBe("/w/acme");
		expect(screen.queryByRole("region", NOTICE)).toBeNull();
		expect(screen.queryByRole("alertdialog")).toBeNull();
		expect(asked).toStrictEqual([]);
	});

	it("has no active workspace here, so the chrome reads nothing the server would refuse", async () => {
		const { requests } = visit();
		const paths: string[] = [];
		server.events.on("request:start", ({ request }) => {
			paths.push(apiPathOf(request.url));
		});
		renderRouteAtWithRouter("/w/acme");

		await screen.findByRole("heading", { name: "Acme activity" }, ROUTE_RENDER_WAIT);
		server.events.removeAllListeners();
		expect(requests).toHaveLength(1);
		// Membership and the Hephaestus setup are members-only reads of a workspace.
		expect(paths.filter((path) => /^\/workspaces\/[^/]+\//u.test(path))).toStrictEqual([]);
	});

	it.each([
		{ repositories: [], label: "Work" },
		{ repositories: publicActivity().repositories, label: "Pull requests" },
	])(
		"uses the published repositories to name the $label column, never a person's account",
		async ({ repositories, label }) => {
			visit();
			const bob = person("bob", "Bob Brenner");
			server.use(
				http.get("*/public/workspaces/:slug/activity", () =>
					HttpResponse.json(
						publicActivity({
							repositories,
							people: [
								person("ada", "Ada Lovelace"),
								{
									...bob,
									reference: exampleWireReference({
										provider: "GITLAB",
										kind: "person",
										id: "bob",
										title: "Bob Brenner",
										url: "https://gitlab.com/bob",
									}),
								},
							],
						}),
					),
				),
			);
			renderRouteAtWithRouter("/w/acme");
			await screen.findByRole("columnheader", { name: label }, ROUTE_RENDER_WAIT);
			expect(document.documentElement.dataset.provider).toBeUndefined();
		},
	);
});

describe("a signed-in person whose consent is pending", () => {
	it("gives it before the page", async () => {
		server.use(
			...consentOutstanding,
			http.get("*/workspaces", () => HttpResponse.json([])),
		);
		publish();
		const { router } = renderRouteAtWithRouter("/w/acme");

		await waitFor(() => expect(router.state.location.pathname).toBe("/consent"), ROUTE_RENDER_WAIT);
	});
});

/**
 * A member of a workspace that publishes. The notice's state answers when `held` settles, and every
 * answer the member saves lands in `answers`; `saved` holds back the save's reply.
 */
function memberOfPublishingWorkspace({
	held,
	saved,
}: { held?: Promise<void>; saved?: Promise<void> } = {}) {
	const answers: unknown[] = [];
	let seen = false;
	let visible = false;
	server.use(
		http.get("*/workspaces", () =>
			HttpResponse.json([
				workspaceListItem("acme", { displayName: "Acme", publishesPublicActivity: true }),
			]),
		),
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("MEMBER")),
		),
		http.get("*/user/public-activity/workspaces/acme/onboarding", async () => {
			await held;
			return HttpResponse.json({ seen, visible });
		}),
		http.put<PathParams, PublicActivityOnboardingRequest>(
			"*/user/public-activity/workspaces/acme/onboarding",
			async ({ request }) => {
				const body = await request.json();
				answers.push(body);
				await saved;
				seen = true;
				visible = body.visible;
				return HttpResponse.json({ seen, visible });
			},
		),
	);
	vi.stubGlobal("IntersectionObserver", ObserverStub);
	return { answers };
}

describe("a member", () => {
	it("reads the notice's state in the workspace gate, so the notice arrives with the page", async () => {
		const held = deferred();
		memberOfPublishingWorkspace({ held: held.promise });
		renderRouteAtWithRouter("/w/acme");

		// The gate waits for the state, so the page does not render without the notice and then move.
		await act(async () => {
			const elapsed = deferred();
			// oxlint-disable-next-line no-restricted-globals -- proves that the page does not render before the state arrives
			setTimeout(elapsed.resolve, 300);
			await elapsed.promise;
		});
		expect(screen.queryByRole("heading", { level: 1 })).toBeNull();
		held.resolve();

		const heading = await screen.findByRole("heading", { level: 1 }, ROUTE_RENDER_WAIT);
		const notice = screen.getByRole("region", NOTICE);
		expect(precedes(notice, heading)).toBe(true);
	});

	it("sees a notice in the page, not a dialog, and it takes no focus", async () => {
		memberOfPublishingWorkspace();
		renderRouteAtWithRouter("/w/acme");

		const notice = await screen.findByRole("region", NOTICE, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("alertdialog")).toBeNull();
		expect(screen.queryByRole("dialog")).toBeNull();
		expect(notice.contains(document.activeElement)).toBe(false);
		within(notice).getByText(/Right now, public pages hide you\./u);
	});

	it("answers in the notice, which leaves and hands focus to the page heading", async () => {
		const user = userEvent.setup();
		const { answers } = memberOfPublishingWorkspace();
		renderRouteAtWithRouter("/w/acme");

		const notice = await screen.findByRole("region", NOTICE, ROUTE_RENDER_WAIT);
		await user.click(within(notice).getByRole("button", { name: "Show me" }));

		await waitFor(() => expect(answers).toStrictEqual([{ visible: true }]));
		await waitFor(() => expect(screen.queryByRole("region", NOTICE)).toBeNull());
		expect(document.activeElement).toBe(screen.getByRole("heading", { level: 1 }));
	});

	it("keeps focus where the member moved it while the answer was saving", async () => {
		const user = userEvent.setup();
		const saved = deferred();
		const { answers } = memberOfPublishingWorkspace({ saved: saved.promise });
		renderRouteAtWithRouter("/w/acme");

		const notice = await screen.findByRole("region", NOTICE, ROUTE_RENDER_WAIT);
		await user.click(within(notice).getByRole("button", { name: "Hide me" }));
		await waitFor(() => expect(answers).toStrictEqual([{ visible: false }]));
		const elsewhere = screen.getByRole("main");
		elsewhere.focus();
		expect(document.activeElement).toBe(elsewhere);
		saved.resolve();

		await waitFor(() => expect(screen.queryByRole("region", NOTICE)).toBeNull());
		expect(document.activeElement).toBe(elsewhere);
	});

	it("can decide later, and is asked again on the next visit", async () => {
		const user = userEvent.setup();
		const { answers } = memberOfPublishingWorkspace();
		renderRouteAtWithRouter("/w/acme");

		const notice = await screen.findByRole("region", NOTICE, ROUTE_RENDER_WAIT);
		await user.click(within(notice).getByRole("button", { name: "Decide later" }));
		await waitFor(() => expect(screen.queryByRole("region", NOTICE)).toBeNull());
		expect(answers).toStrictEqual([]);
		cleanup();

		renderRouteAtWithRouter("/w/acme");
		await screen.findByRole("region", NOTICE, ROUTE_RENDER_WAIT);
	});

	it("is not asked where the workspace does not publish", async () => {
		const asked = vi.fn();
		server.use(
			http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
			http.get("*/workspaces/:workspaceSlug/members/me", () =>
				HttpResponse.json(ownMembership("MEMBER")),
			),
			http.get("*/user/public-activity/workspaces/acme/onboarding", () => {
				asked();
				return HttpResponse.json({ seen: false, visible: false });
			}),
		);
		vi.stubGlobal("IntersectionObserver", ObserverStub);
		renderRouteAtWithRouter("/w/acme");

		await screen.findByRole("heading", { level: 1, name: "Work" }, ROUTE_RENDER_WAIT);
		expect(asked).not.toHaveBeenCalled();
		expect(screen.queryByRole("region", { name: /has a public activity page$/u })).toBeNull();
	});
});
