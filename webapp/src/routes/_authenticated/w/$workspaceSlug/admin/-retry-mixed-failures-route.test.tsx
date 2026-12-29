import { act, cleanup, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { http, HttpResponse } from "msw";
import { beforeAll, expect, it, onTestFinished } from "vitest";

import { getAllTeamsQueryKey, listWorkspacesQueryKey } from "@/api/@tanstack/react-query.gen";
import { currentUser } from "@/mocks/fixtures/auth";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { server } from "@/mocks/server";
import { membersRead, viewOf } from "@/routes/_authenticated/w/$workspaceSlug/-members-read";
import { workspaceMembershipQueryOptions } from "@/runtime/auth/guard";
import { deferred } from "@/test/async";
import {
	loadRouteCode,
	renderRouteAt,
	ROUTE_RENDER_WAIT,
	testQueryClient,
} from "@/test/router-harness";

beforeAll(
	async () => loadRouteCode("/w/acme/admin/settings", "/w/acme/people/manage"),
	ROUTE_RENDER_WAIT.timeout,
);

/**
 * One Retry covers every failed read on the page. It stays pending until each one it started has
 * settled, also when workspace access fails again first and its error takes the place of the other.
 */

function failure(detail: string, status = 503) {
	return HttpResponse.json({ status, detail }, { status });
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
		fail: (detail: string, status?: number) => {
			answer = () => failure(detail, status);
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
		http.get("*/workspaces/acme/notices", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/practices", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/model-assignments", () => HttpResponse.json([])),
		http.get("*/workspaces/acme/onboarding/settings", () =>
			HttpResponse.json({
				enabled: false,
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
		http.get("*/workspaces/acme/conversation", () => new HttpResponse(null, { status: 404 })),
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
		url: "/w/acme/admin/settings",
		heading: "Capabilities",
		read: "membership",
		key: workspaceMembershipQueryOptions("acme").queryKey,
	},
	members: {
		url: "/w/acme/people/manage",
		heading: "Manage people",
		read: "members",
		key: membersRead("acme", viewOf({}), {}).queryKey,
	},
	teams: {
		url: "/w/acme/people/manage",
		heading: "Manage people",
		read: "teams",
		key: getAllTeamsQueryKey(slug),
	},
} as const;

const pages = ["settings", "members", "teams"] as const;
const unavailable = "Workspace list was unavailable.";
const answers = [
	{ status: 503, keepsRetry: true, detail: unavailable },
	{ status: 403, keepsRetry: false, detail: "Access to the workspace list was refused." },
] as const;

it.each(pages.flatMap((page) => answers.map((answer) => ({ page, ...answer }))))(
	"$page keeps Retry pending when a $status arrives before the other read settles",
	async ({ page, status, keepsRetry, detail }) => {
		onTestFinished(cleanup);
		const reads = workspaceReads();
		const { url, heading, read, key } = primary[page];
		const slow = reads[read];
		const client = renderRouteAt(url, testQueryClient({ staleTime: 30_000, retryOnMount: false }));
		const main = await screen.findByRole("main", {}, ROUTE_RENDER_WAIT);
		await within(main).findByRole("heading", { name: heading }, ROUTE_RENDER_WAIT);
		await waitFor(() =>
			expect(client.getQueryState(listWorkspacesQueryKey())?.status).toBe("success"),
		);
		await waitFor(() => expect(client.getQueryState(key)?.status).toBe("success"));
		reads.workspaces.fail(unavailable);
		slow.fail("The other read was unavailable.");
		await act(async () => {
			await Promise.all([
				client.refetchQueries({ queryKey: listWorkspacesQueryKey(), exact: true }),
				client.refetchQueries({ queryKey: key, exact: true }),
			]);
		});
		const retry = await within(main).findByRole("button", { name: "Retry" });
		reads.workspaces.fail(detail, status);
		const release = slow.pause();
		const expectedReads = slow.count() + 1;
		try {
			retry.focus();
			await userEvent.keyboard("{Enter}");
			await waitFor(() => expect(slow.count()).toBe(expectedReads));
			await waitFor(() =>
				expect(client.getQueryState(listWorkspacesQueryKey())?.fetchStatus).toBe("idle"),
			);
			await within(main).findByText(new RegExp(detail, "u"));
			expect(client.getQueryState(key)?.fetchStatus).toBe("fetching");
			expect(retry.isConnected).toBe(true);
			expect(document.activeElement).toBe(retry);
			expect(within(main).getByRole("button", { name: "Retrying…" })).toBe(retry);
			expect(retry.getAttribute("aria-disabled")).toBe("true");
		} finally {
			release();
			await waitFor(() => expect(client.getQueryState(key)?.fetchStatus).toBe("idle"));
		}
		await waitFor(() =>
			expect(within(main).queryByRole("button", { name: "Retrying…" })).toBeNull(),
		);
		expect(retry.isConnected).toBe(keepsRetry);
	},
);
