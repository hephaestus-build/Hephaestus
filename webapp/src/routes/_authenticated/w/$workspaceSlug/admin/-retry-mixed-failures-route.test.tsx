import { act, cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeAll, expect, it, onTestFinished } from "vitest";

import { getAllTeamsQueryKey, listWorkspacesQueryKey } from "@/api/@tanstack/react-query.gen";
import { currentUser } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { membersRead, viewOf } from "@/routes/_authenticated/w/$workspaceSlug/admin/-members-read";
import { workspaceMembershipQueryOptions } from "@/runtime/auth/guard";
import { deferred } from "@/test/async";
import {
	loadRouteCode,
	renderRouteAt,
	ROUTE_RENDER_WAIT,
	testQueryClient,
} from "@/test/router-harness";

beforeAll(
	async () =>
		loadRouteCode("/w/acme/admin/settings", "/w/acme/admin/members", "/w/acme/admin/teams"),
	ROUTE_RENDER_WAIT.timeout,
);

/**
 * One Retry covers every failed read on the page. It stays pending until each one it started has
 * settled, also when workspace access fails again first and its error takes the place of the other.
 */

function failure(detail: string) {
	return HttpResponse.json({ status: 503, detail }, { status: 503 });
}

function mutableRead(endpoint: string, success: () => Response) {
	let answer = success;
	let hold = Promise.resolve();
	let count = 0;
	server.use(
		http.get(endpoint, async () => {
			count += 1;
			await hold;
			return answer();
		}),
	);
	return {
		fail: (detail: string) => {
			answer = () => failure(detail);
		},
		recover: () => {
			answer = success;
		},
		pause: () => {
			const release = deferred();
			hold = release.promise;
			return release.resolve;
		},
		count: () => count,
	};
}

function workspaceReads() {
	server.use(
		http.get("*/user", () =>
			HttpResponse.json({ ...currentUser, appRole: "APP_USER", roles: ["ROLE_USER"] }),
		),
		http.get("*/workspaces/acme", () => HttpResponse.json(workspaceListItem("acme"))),
		http.get("*/workspaces/acme/connections/catalog", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/practices", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/model-assignments", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/onboarding/settings", () =>
			HttpResponse.json({
				enabled: false,
				aiChoiceRequired: false,
				requiredConnectionIds: [],
				revision: 1,
			}),
		),
		http.get("*/workspaces/acme/practices/feedback-modes", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/practices/reviews", () =>
			HttpResponse.json({ content: [], totalElements: 0 }),
		),
		http.get("*/workspaces/acme/public-activity", () => HttpResponse.json({ published: false })),
		http.get("*/workspaces/acme/activity/hidden-contributors", () => HttpResponse.json([])),
	);
	return {
		workspaces: mutableRead("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		membership: mutableRead("*/workspaces/acme/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		members: mutableRead("*/workspaces/acme/members", () =>
			HttpResponse.json({
				content: [],
				totalElements: 0,
				page: 0,
				size: 10,
				totalPages: 0,
			}),
		),
		teams: mutableRead("*/workspaces/acme/teams", () => HttpResponse.json([])),
	};
}

const slug = { path: { workspaceSlug: "acme" } };
const primary = {
	settings: {
		heading: "Capabilities",
		read: "membership",
		key: workspaceMembershipQueryOptions("acme").queryKey,
	},
	members: { heading: "Members", read: "members", key: membersRead("acme", viewOf({})).queryKey },
	teams: { heading: "Team setup", read: "teams", key: getAllTeamsQueryKey(slug) },
} as const;

it.each(["settings", "members", "teams"] as const)(
	"%s keeps its Retry pending until every failed read settles",
	async (page) => {
		onTestFinished(cleanup);
		const reads = workspaceReads();
		const { heading, read, key } = primary[page];
		const slow = reads[read];
		const client = renderRouteAt(
			`/w/acme/admin/${page}`,
			testQueryClient({ staleTime: 30_000, retryOnMount: false }),
		);
		const main = await screen.findByRole("main", {}, ROUTE_RENDER_WAIT);
		await within(main).findByRole("heading", { name: heading }, ROUTE_RENDER_WAIT);
		await waitFor(() =>
			expect(client.getQueryState(listWorkspacesQueryKey())?.status).toBe("success"),
		);
		await waitFor(() => expect(client.getQueryState(key)?.status).toBe("success"));
		reads.workspaces.fail("Workspace list was unavailable.");
		slow.fail("The other read was unavailable.");
		await act(async () => {
			await Promise.all([
				client.refetchQueries({ queryKey: listWorkspacesQueryKey(), exact: true }),
				client.refetchQueries({ queryKey: key, exact: true }),
			]);
		});
		const retry = await within(main).findByRole("button", { name: "Retry" });
		reads.workspaces.fail("The workspace list failed again.");
		const release = slow.pause();
		const expectedReads = slow.count() + 1;
		try {
			retry.focus();
			await userEvent.keyboard("{Enter}");
			await waitFor(() => expect(slow.count()).toBe(expectedReads));
			await waitFor(() =>
				expect(client.getQueryState(listWorkspacesQueryKey())?.fetchStatus).toBe("idle"),
			);
			expect(client.getQueryState(listWorkspacesQueryKey())?.status).toBe("error");
			expect(client.getQueryState(key)?.fetchStatus).toBe("fetching");
			expect(retry.getAttribute("aria-disabled")).toBe("true");
		} finally {
			release();
			await waitFor(() => expect(client.getQueryState(key)?.fetchStatus).toBe("idle"));
		}
	},
);
