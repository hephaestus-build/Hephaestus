import { act, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { beforeAll, assert, beforeEach, expect, it, vi } from "vitest";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { peopleOf, PEOPLE } from "@/stories/activity-story-data";
import { exampleReference } from "@/stories/integrations/test-data";
import { ObserverStub } from "@/test/observers";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAtWithRouter } from "@/test/router-harness";
import { personActivityDetail } from "./-workspace-details";

const workspace = workspaceListItem("acme", {
	activitySources: ["GITHUB", "GITLAB"].map((provider, index) =>
		exampleReference({
			provider,
			kind: "tool",
			id: String(index + 17),
			sourceKey: String(index + 17),
		}),
	),
});
const pathname = "/w/acme/people/7";
const address = `${pathname}?source=17&team=core&repo=acme/api&range=all`;
beforeAll(async () => loadRouteCode(address), ROUTE_RENDER_WAIT.timeout);
const reads: URL[] = [];
beforeEach(() => {
	vi.stubGlobal("IntersectionObserver", ObserverStub);
	reads.length = 0;
	const people = peopleOf(PEOPLE);
	const [row] = people.people;
	assert(row);
	const person = {
		...row.person,
		id: 7,
		reference: exampleReference({
			provider: "GITHUB",
			kind: "person",
			id: "7",
			title: "Ada",
			sourceKey: "17",
		}),
	};
	server.use(
		http.get("*/workspaces/acme/conversation", () =>
			HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
		),
		http.get("*/workspaces/acme/members/me", () => HttpResponse.json(ownMembership())),
		http.get("*/workspaces", () => HttpResponse.json([workspace])),
		http.get("*/workspaces/acme/activity/people", ({ request }) => {
			reads.push(new URL(request.url));
			return HttpResponse.json({ ...people, people: [{ ...row, person }] });
		}),
		http.get("*/workspaces/acme/activity/people/:userId", ({ request }) => {
			reads.push(new URL(request.url));
			return HttpResponse.json({
				person,
				kind: "PERSON",
				counts: row.counts,
				from: people.from,
				to: people.to,
				actionSeries: { days: [], weeks: [] },
				weeks: [],
				repositories: [],
				breakdown: {
					pullRequestsClosed: 0,
					approvals: 2,
					changeRequests: 1,
					commentReviews: 0,
					discussionComments: 4,
					codeComments: 0,
					issuesClosed: 0,
				},
			});
		}),
		http.get("*/workspaces/acme/activity/people/:userId/work", ({ request }) => {
			reads.push(new URL(request.url));
			return HttpResponse.json({ content: [], hasMore: false });
		}),
	);
});
it("keeps the person and filters when opening and closing a category", async () => {
	const user = userEvent.setup();
	const { router } = renderRouteAtWithRouter(address);
	await user.click(await screen.findByRole("button", { name: /^Reviews/u }, ROUTE_RENDER_WAIT));
	await waitFor(() =>
		expect(reads.some((url) => url.searchParams.getAll("kinds").includes("REVIEW_APPROVED"))).toBe(
			true,
		),
	);
	await user.click(screen.getByRole("button", { name: "All activity" }));
	await screen.findByRole("button", { name: /^Reviews/u });
	expect(router.state.location.pathname).toBe(pathname);
	expect(screen.queryByRole("dialog")).toBeNull();
	for (const url of reads) {
		expect(url.pathname).toMatch(/\/activity\/people(?:\/7(?:\/work)?)?$/u);
		expect(url.searchParams.getAll("repo")).toStrictEqual(["source:17", "acme/api"]);
		expect(url.searchParams.get("team")).toBe("core");
	}

	for (const [personId, source] of [
		["8", "17"],
		["7", "18"],
	] as const) {
		reads.length = 0;
		await act(async () => {
			await router.navigate({
				to: "/w/$workspaceSlug/people/$personId",
				params: { workspaceSlug: "acme", personId },
				search: { source, range: "all" },
			});
		});
		await screen.findByText("This person’s activity is unavailable", {}, ROUTE_RENDER_WAIT);
		expect(reads.map((url) => url.pathname.split("/").at(-1))).toStrictEqual(["people"]);
		expect(screen.queryByRole("button", { name: /^Reviews/u })).toBeNull();
	}
});
it("only resolves person drawers with an unambiguous workspace, source and id", () => {
	const search = { source: "17" };
	expect(personActivityDetail(workspace, { pathname, search })).toBeDefined();
	expect(
		personActivityDetail({ ...workspace, status: "SUSPENDED" }, { pathname, search }),
	).toBeUndefined();
	for (const path of [
		"/w/other/people/7",
		"/w/acme/people/0",
		"/w/acme/people/ada",
		"/w/acme/people/9007199254740992",
	]) {
		expect(personActivityDetail(workspace, { pathname: path, search })).toBeUndefined();
	}
	for (const invalid of [
		{},
		{ source: "removed" },
		{ source: "17", settings: "account" },
		{ source: "17", detail: ["person:ada"] },
		{ source: ["17"] },
		{ source: "17", repo: "source:18" },
	]) {
		expect(personActivityDetail(workspace, { pathname, search: invalid })).toBeUndefined();
	}
});
