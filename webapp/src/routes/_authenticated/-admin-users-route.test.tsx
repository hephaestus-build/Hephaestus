import { act, screen, waitFor, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { HttpResponse, http } from "msw";
import { assert, beforeAll, describe, expect, it, onTestFinished } from "vitest";

import { adminListUsersInfiniteQueryKey } from "@/api/@tanstack/react-query.gen";
import type { AdminAccountView, SilentMode } from "@/api/types.gen";
import { problemType } from "@/lib/problem-detail";
import { currentUser } from "@/mocks/fixtures/auth";
import { server } from "@/mocks/server";
import { deferred, type Deferred } from "@/test/async";
import { expectPendingRetry } from "@/test/read-retry";
import {
	ROUTE_RENDER_WAIT,
	renderRouteAt,
	renderRouteAtWithRouter,
	loadRouteCode,
} from "@/test/router-harness";

// Mounting the real route pulls in the whole admin layout and its lazy modules.
beforeAll(async () => loadRouteCode("/admin/users"), ROUTE_RENDER_WAIT.timeout);

const accountPage = (content: unknown[], page = 0, totalPages = 1) => ({
	content,
	page,
	size: 25,
	totalElements: content.length,
	totalPages,
});

const stepUpRefusal = () =>
	HttpResponse.json(
		{
			status: 403,
			title: "Confirm access",
			detail: "This action requires a recent sign-in.",
			type: problemType("step-up-required"),
			maxAgeSeconds: 300,
		},
		{ status: 403 },
	);

/** Opens one row's action menu and picks an item from it. */
async function chooseRowAction(rowName: string, action: string) {
	const user = userEvent.setup();
	await user.click(await screen.findByRole("button", { name: rowName }, ROUTE_RENDER_WAIT));
	await user.click(await screen.findByRole("menuitem", { name: action }));
	return user;
}

function serveRoleChanges(earlierAccounts: AdminAccountView[] = [], failFirstChange = false) {
	let account: AdminAccountView = {
		id: 7,
		displayName: "Ada Lovelace",
		primaryEmail: "ada@example.com",
		appRole: "USER",
		organizationAdmin: false,
		status: "ACTIVE",
	};
	const reads: AdminAccountView["appRole"][] = [];
	const pages: number[] = [];
	const changes: { id: string; body: unknown }[] = [];
	server.use(
		http.get("*/admin/users", ({ request }) => {
			const page = Number(new URL(request.url).searchParams.get("page") ?? 0);
			reads.push(account.appRole);
			pages.push(page);
			const all = [...earlierAccounts, account];
			return HttpResponse.json(
				accountPage(all.slice(page * 25, (page + 1) * 25), page, Math.ceil(all.length / 25)),
			);
		}),
		http.patch("*/admin/users/:id/organization-admin", async ({ params, request }) => {
			const body = await request.json();
			changes.push({ id: String(params.id), body });
			account = { ...account, organizationAdmin: !account.organizationAdmin };
			return new HttpResponse(null, { status: 204 });
		}),
		http.patch("*/admin/users/:id", async ({ params, request }) => {
			changes.push({ id: String(params.id), body: await request.json() });
			if (failFirstChange && changes.length === 1) {
				return HttpResponse.json(
					{ status: 503, detail: "Role update unavailable." },
					{ status: 503 },
				);
			}
			account = { ...account, appRole: "APP_ADMIN" };
			return HttpResponse.json(account);
		}),
	);
	return { reads, pages, changes };
}

describe("instance users route", () => {
	it("keeps the same Retry focused while the next page loads again", async () => {
		const held = deferred<Response>();
		const ada = {
			id: 7,
			displayName: "Ada Lovelace",
			appRole: "USER",
			organizationAdmin: false,
			status: "ACTIVE",
		};
		const grace = {
			id: 8,
			displayName: "Grace Hopper",
			appRole: "USER",
			organizationAdmin: false,
			status: "ACTIVE",
		};
		const replies = [
			HttpResponse.json(accountPage([ada], 0, 2)),
			HttpResponse.json({ status: 503 }, { status: 503 }),
			held.promise,
		];
		const pages: number[] = [];
		server.use(
			http.get("*/admin/users", async ({ request }) => {
				pages.push(Number(new URL(request.url).searchParams.get("page")));
				const response = replies.shift();
				assert(response);
				return response;
			}),
		);
		renderRouteAt("/admin/users");
		const user = userEvent.setup();
		try {
			await user.click(
				await screen.findByRole("button", { name: "Show more accounts" }, ROUTE_RENDER_WAIT),
			);
			const title = await screen.findByText("We could not load more accounts");
			const alert = title.closest<HTMLElement>('[role="alert"]');
			assert(alert);
			const retry = within(alert).getByRole("button", { name: "Retry" });
			await expectPendingRetry(retry, () => pages.length, user);
			screen.getByText("We could not load more accounts");
			within(screen.getByRole("table", { name: "Accounts" })).getByText("Ada Lovelace");
			expect(pages).toStrictEqual([0, 1, 1]);
		} finally {
			held.resolve(HttpResponse.json(accountPage([grace], 1, 2)));
		}
		await screen.findByText("Grace Hopper");
		expect(screen.queryByText("We could not load more accounts")).toBeNull();
	});

	it("grants and revokes organization admin without changing the instance role", async () => {
		const { reads, changes } = serveRoleChanges();
		renderRouteAt("/admin/users");
		for (const action of ["Grant organization admin", "Revoke organization admin"]) {
			const user = await chooseRowAction("Actions for Ada Lovelace", action);
			const dialog = await screen.findByRole("alertdialog", { name: `${action}?` });
			await user.click(within(dialog).getByRole("button", { name: action }));
			await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		}
		expect(changes).toStrictEqual([
			{ id: "7", body: { granted: true } },
			{ id: "7", body: { granted: false } },
		]);
		expect(reads).toStrictEqual(["USER", "USER", "USER"]);
	});

	it("shows the saved role and its inverse action after a successful role change", async () => {
		const { reads, changes } = serveRoleChanges();
		renderRouteAt("/admin/users");
		const table = await screen.findByRole("table", { name: "Accounts" }, ROUTE_RENDER_WAIT);
		const row = await within(table).findByRole("row", { name: /Ada Lovelace/u });
		within(row).getByText("User", { exact: true });
		const user = await chooseRowAction("Actions for Ada Lovelace", "Grant instance admin");
		const dialog = await screen.findByRole("alertdialog", { name: "Grant instance admin?" });
		await user.click(within(dialog).getByRole("button", { name: "Grant instance admin" }));

		await screen.findByText("Role updated to Instance admin");
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		expect(changes).toStrictEqual([{ id: "7", body: { appRole: "APP_ADMIN" } }]);
		expect.soft(reads).toStrictEqual(["USER", "APP_ADMIN"]);
		await within(table).findByText("Instance admin", { exact: true });
		await user.click(screen.getByRole("button", { name: "Actions for Ada Lovelace" }));
		await screen.findByRole("menuitem", { name: "Revoke instance admin" });
		expect(screen.queryByRole("menuitem", { name: "Grant instance admin" })).toBeNull();
	});

	it("lets the reader close the role dialog while it saves, and reports a later refusal", async () => {
		const held = deferred();
		server.use(
			http.get("*/admin/users", () =>
				HttpResponse.json(
					accountPage([
						{
							id: 7,
							displayName: "Ada Lovelace",
							primaryEmail: "ada@example.com",
							appRole: "USER",
							organizationAdmin: false,
							status: "ACTIVE",
						},
					]),
				),
			),
			http.patch("*/admin/users/:id", async () => {
				await held.promise;
				return HttpResponse.json(
					{ status: 503, detail: "Role update unavailable." },
					{ status: 503 },
				);
			}),
		);
		try {
			renderRouteAt("/admin/users");
			const user = await chooseRowAction("Actions for Ada Lovelace", "Grant instance admin");
			const dialog = await screen.findByRole("alertdialog", { name: "Grant instance admin?" });
			await user.click(within(dialog).getByRole("button", { name: "Grant instance admin" }));
			await user.click(within(dialog).getByRole("button", { name: "Cancel" }));
			await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());

			held.resolve();
			await screen.findByText("Role update unavailable.");
		} finally {
			held.resolve();
		}
	});

	it("keeps loaded pages after a failed role update and refreshes them after a successful retry", async () => {
		const earlierAccounts = Array.from(
			{ length: 25 },
			(_, index) =>
				({
					id: 100 + index,
					displayName: `Other account ${index}`,
					primaryEmail: `other-${index}@example.com`,
					appRole: "USER",
					organizationAdmin: false,
					status: "ACTIVE",
				}) satisfies AdminAccountView,
		);
		const { reads, pages, changes } = serveRoleChanges(earlierAccounts, true);
		renderRouteAt("/admin/users");
		const user = userEvent.setup();
		await user.click(
			await screen.findByRole("button", { name: "Show more accounts" }, ROUTE_RENDER_WAIT),
		);
		await chooseRowAction("Actions for Ada Lovelace", "Grant instance admin");
		const dialog = await screen.findByRole("alertdialog", { name: "Grant instance admin?" });
		await user.click(within(dialog).getByRole("button", { name: "Grant instance admin" }));

		await within(dialog).findByText("Role update unavailable.");
		expect(reads).toStrictEqual(["USER", "USER"]);
		expect(pages).toStrictEqual([0, 1]);
		const table = screen.getByRole("table", { name: "Accounts", hidden: true });
		expect(within(table).getAllByRole("row", { hidden: true })).toHaveLength(27);
		expect(within(table).getByText("ada@example.com").closest("tr")?.textContent).toContain("User");

		await user.click(within(dialog).getByRole("button", { name: "Grant instance admin" }));
		await screen.findByText("Role updated to Instance admin");
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		await within(table).findByText("Instance admin", { exact: true });
		expect(reads).toStrictEqual(["USER", "USER", "APP_ADMIN", "APP_ADMIN"]);
		expect(pages).toStrictEqual([0, 1, 0, 1]);
		expect(changes).toStrictEqual([
			{ id: "7", body: { appRole: "APP_ADMIN" } },
			{ id: "7", body: { appRole: "APP_ADMIN" } },
		]);
		expect(within(table).getAllByRole("row")).toHaveLength(27);
		within(table).getByText("other-0@example.com");
		within(table).getByText("other-24@example.com");
	});

	it("offers only the sign-in providers this account is linked to when a role change is refused", async () => {
		let roleChanges = 0;
		server.use(
			http.patch("*/admin/users/:id", () => {
				roleChanges += 1;
				return stepUpRefusal();
			}),
			// The instance also offers GitHub, but this account has only ever signed in with GitLab.
			http.get("*/user", () =>
				HttpResponse.json({
					...currentUser,
					linkedProviders: [{ serverId: 12, type: "GITLAB", serverUrl: "https://gitlab.lrz.de" }],
				}),
			),
		);

		renderRouteAt("/admin/users");
		const user = await chooseRowAction("Actions for Ada Lovelace", "Grant instance admin");
		await user.click(await screen.findByRole("button", { name: "Grant instance admin" }));

		const dialog = await screen.findByRole("dialog", { name: "Confirm access" });
		await within(dialog).findByText(/within 5 minutes/u);

		expect(screen.getByRole("button", { name: "Continue with GitLab" })).not.toBeNull();
		// Signing in with GitHub here would resolve a different account and end this session.
		expect(screen.queryByRole("button", { name: "Continue with GitHub" })).toBeNull();

		// The ask replaces the confirmation it came from rather than stacking on top of it. The
		// confirmation stays mounted until its exit ends, so wait for it to leave.
		await waitFor(() => expect(screen.queryByText("Grant instance admin?")).toBeNull());

		await user.click(screen.getByRole("button", { name: "Close" }));
		await waitFor(() =>
			expect(screen.queryByRole("dialog", { name: "Confirm access" })).toBeNull(),
		);
		// Dismissing the ask abandons the action; it must not be replayed against the same refusal.
		expect(roleChanges).toBe(1);
	});

	it("asks for a fresh sign-in instead of reporting a force sign-out failure", async () => {
		server.use(http.delete("*/admin/users/:id/sessions", () => stepUpRefusal()));

		renderRouteAt("/admin/users");
		const user = await chooseRowAction("Actions for Ada Lovelace", "Force sign out");
		await user.click(await screen.findByRole("button", { name: "Force sign out" }));

		await screen.findByRole("dialog", { name: "Confirm access" });
		expect(screen.queryByText(/could not sign the account out/u)).toBeNull();
	});

	it("says that a forced sign-out ended every session, without a count of devices", async () => {
		server.use(http.delete("*/admin/users/:id/sessions", () => HttpResponse.json({ revoked: 2 })));

		renderRouteAt("/admin/users");
		const user = await chooseRowAction("Actions for Ada Lovelace", "Force sign out");
		await user.click(await screen.findByRole("button", { name: "Force sign out" }));

		await screen.findByText("Signed out everywhere.");
	});

	it("blocks an account after confirmation and then offers to unblock it", async () => {
		let account: AdminAccountView = {
			id: 7,
			displayName: "Ada Lovelace",
			primaryEmail: "ada@example.com",
			appRole: "USER",
			organizationAdmin: false,
			status: "ACTIVE",
		};
		const changes: unknown[] = [];
		server.use(
			http.get("*/admin/users", () => HttpResponse.json(accountPage([account]))),
			http.patch("*/admin/users/:id/status", async ({ request }) => {
				changes.push(await request.json());
				account = { ...account, status: "BLOCKED" };
				return HttpResponse.json(account);
			}),
		);

		renderRouteAt("/admin/users");
		const user = await chooseRowAction("Actions for Ada Lovelace", "Block account");
		const dialog = await screen.findByRole("alertdialog", { name: "Block Ada Lovelace?" });
		await user.click(within(dialog).getByRole("button", { name: "Block account" }));

		await screen.findByText("Ada Lovelace is blocked and signed out everywhere.");
		expect(changes).toStrictEqual([{ status: "BLOCKED" }]);
		const table = screen.getByRole("table", { name: "Accounts" });
		await within(table).findByText("Blocked", { exact: true });
		await user.click(screen.getByRole("button", { name: "Actions for Ada Lovelace" }));
		await screen.findByRole("menuitem", { name: "Unblock account" });
		expect(screen.queryByRole("menuitem", { name: "Block account" })).toBeNull();
	});

	it("asks for a fresh sign-in instead of reporting a block failure", async () => {
		server.use(http.patch("*/admin/users/:id/status", () => stepUpRefusal()));

		renderRouteAt("/admin/users");
		const user = await chooseRowAction("Actions for Ada Lovelace", "Block account");
		await user.click(await screen.findByRole("button", { name: "Block account" }));

		await screen.findByRole("dialog", { name: "Confirm access" });
		expect(screen.queryByText(/could not change the account/u)).toBeNull();
	});

	it("says nothing about a recent sign-in when the refusal is an ordinary one", async () => {
		server.use(
			http.patch("*/admin/users/:id", () =>
				HttpResponse.json(
					{
						status: 409,
						detail: "You cannot revoke the last admin. Grant admin to another account first.",
					},
					{ status: 409 },
				),
			),
		);

		renderRouteAt("/admin/users");
		const user = await chooseRowAction("Actions for Ada Lovelace", "Grant instance admin");
		await user.click(await screen.findByRole("button", { name: "Grant instance admin" }));

		const refusal = await within(await screen.findByRole("alertdialog")).findByRole("alert");
		expect(refusal.textContent).toBe(
			"You cannot revoke the last admin. Grant admin to another account first.",
		);
		expect(screen.queryByRole("dialog", { name: "Confirm access" })).toBeNull();
	});
});

/**
 * Edits the search, then waits for the router to resolve the address with `q` and for React to commit
 * everything that follows from it. The list filters a deferred copy of the term, so its rows and count
 * render a low-priority pass later; `act` flushes that pass before it returns.
 */
async function searched(
	router: ReturnType<typeof renderRouteAtWithRouter>["router"],
	edit: () => Promise<void>,
	q: string | undefined,
) {
	const resolved = deferred<undefined>();
	const unsubscribe = router.subscribe("onResolved", () => {
		if (router.state.location.search.q === q) {
			resolved.resolve(undefined);
		}
	});
	try {
		await act(async () => {
			await edit();
			await resolved.promise;
		});
	} finally {
		unsubscribe();
	}
}

function serveSearchContinuation(
	accounts: AdminAccountView[],
	nextAccount: AdminAccountView,
	continuation: Deferred<Response>,
	unexpectedContinuation: Deferred<Response>,
) {
	const reads: number[] = [];
	let explicitRetry = false;
	server.use(
		// A healthy delivery state keeps the admin layout's own Retry out of this list's.
		http.get("*/admin/settings/silent-mode", () =>
			HttpResponse.json({ etag: "1", engaged: false } satisfies SilentMode),
		),
		http.get("*/admin/users", async ({ request }) => {
			const page = Number(new URL(request.url).searchParams.get("page") ?? 0);
			reads.push(page);
			if (page === 0) {
				return HttpResponse.json(accountPage(accounts, 0, 2));
			}
			if (reads.length === 2) {
				return continuation.promise;
			}
			// Hold an unsolicited retry so this proof cannot cause a request storm.
			if (!explicitRetry) {
				return unexpectedContinuation.promise;
			}
			return HttpResponse.json(accountPage([nextAccount], 1, 2));
		}),
	);
	return {
		reads,
		allowRetry: () => {
			explicitRetry = true;
		},
	};
}

describe("instance users list lifecycle", () => {
	it("retains partial search results after a failed next page and waits for an explicit retry", async () => {
		const accounts = [
			{
				id: 700,
				displayName: "Lifecycle match Ada",
				primaryEmail: "lifecycle-0@example.com",
				appRole: "USER",
				organizationAdmin: false,
				status: "ACTIVE",
			} satisfies AdminAccountView,
			...Array.from(
				{ length: 24 },
				(_, index) =>
					({
						id: 701 + index,
						displayName: `Lifecycle account ${index + 1}`,
						primaryEmail: `lifecycle-${index + 1}@example.com`,
						appRole: "USER",
						organizationAdmin: false,
						status: "ACTIVE",
					}) satisfies AdminAccountView,
			),
		];
		const nextAccount = {
			id: 725,
			displayName: "Lifecycle match Grace",
			primaryEmail: "lifecycle-grace@example.com",
			appRole: "USER",
			organizationAdmin: false,
			status: "ACTIVE",
		} satisfies AdminAccountView;
		const continuation = deferred<Response>();
		const unexpectedContinuation = deferred<Response>();
		const { reads, allowRetry } = serveSearchContinuation(
			accounts,
			nextAccount,
			continuation,
			unexpectedContinuation,
		);
		// Releases the held reads after Testing Library's cleanup unmounts the page. A `finally` block
		// runs in a body that outlives its timeout, and its cleanup would unmount the next test's page.
		onTestFinished(() => {
			continuation.resolve(HttpResponse.json(accountPage([])));
			unexpectedContinuation.resolve(HttpResponse.json(accountPage([])));
		});

		const { router } = renderRouteAtWithRouter("/admin/users");
		await screen.findByText("lifecycle-0@example.com", {}, ROUTE_RENDER_WAIT);
		const user = userEvent.setup();
		const search = screen.getByRole("searchbox", { name: "Search accounts" });
		// Each edit of the search navigates and renders the page again. A paste enters a term in one
		// edit, where typing it would repeat that work for each character.
		await user.click(search);
		await user.paste("match");
		await waitFor(() => expect(reads).toStrictEqual([0, 1]));
		expect(router.state.location.search.q).toBe("match");
		screen.getByText("Showing 1 of 25 loaded accounts");
		expect(screen.queryByText("No accounts found")).toBeNull();

		await act(async () => {
			continuation.resolve(
				HttpResponse.json(
					{ status: 503, detail: "Account search continuation unavailable." },
					{ status: 503 },
				),
			);
		});
		await waitFor(() =>
			expect(
				[
					reads.length > 2,
					screen.queryByText("We could not load accounts") !== null,
					screen.queryByRole("button", { name: /retry/iu }) !== null,
				].some(Boolean),
			).toBe(true),
		);
		expect.soft(screen.queryByText("lifecycle-0@example.com")).not.toBeNull();
		expect.soft(screen.queryByText("Showing 1 of 25 loaded accounts")).not.toBeNull();
		expect.soft(screen.queryByText("No accounts found")).toBeNull();
		expect(reads, "A failed continuation must wait for deliberate retry").toStrictEqual([0, 1]);
		const retry = within(screen.getByRole("main")).getByRole("button", {
			name: "Retry",
		});
		allowRetry();
		await user.click(retry);
		await screen.findByText("lifecycle-grace@example.com");
		expect(reads).toStrictEqual([0, 1, 1]);
		screen.getByText("Showing 2 of 26 loaded accounts");
		expect(router.state.location.search.q).toBe("match");
		expect(screen.queryByRole("button", { name: "Show more accounts" })).toBeNull();
		await searched(
			router,
			async () => user.click(screen.getByRole("button", { name: "Clear search" })),
			undefined,
		);
		expect(document.activeElement).toBe(search);
		screen.getByText("Showing 26 accounts");
		await searched(router, async () => user.paste("no-such-account"), "no-such-account");
		screen.getByText("No accounts found");
		expect(reads).toStrictEqual([0, 1, 1]);
	});

	it("discards refused account data and pending action intent until a new authorized read succeeds", async () => {
		const oldAccount = {
			id: 800,
			displayName: "Lifecycle Ada",
			primaryEmail: "lifecycle-ada@example.com",
			appRole: "USER",
			organizationAdmin: false,
			status: "ACTIVE",
		} satisfies AdminAccountView;
		const freshAccount = {
			id: 801,
			displayName: "Lifecycle Grace",
			primaryEmail: "lifecycle-grace@example.com",
			appRole: "USER",
			organizationAdmin: false,
			status: "ACTIVE",
		} satisfies AdminAccountView;
		let response: Response = HttpResponse.json(accountPage([oldAccount]));
		const reads: { page: number; status: number }[] = [];
		let mutations = 0;
		server.use(
			http.get("*/admin/users", ({ request }) => {
				reads.push({
					page: Number(new URL(request.url).searchParams.get("page")),
					status: response.status,
				});
				return response.clone();
			}),
			http.patch("*/admin/users/:id", () => {
				mutations += 1;
				return HttpResponse.json(oldAccount);
			}),
		);
		const queryClient = renderRouteAt("/admin/users");
		await screen.findByText("lifecycle-ada@example.com", {}, ROUTE_RENDER_WAIT);
		await chooseRowAction("Actions for Lifecycle Ada", "Grant instance admin");
		await screen.findByRole("alertdialog", { name: "Grant instance admin?" });
		const refresh = async () => {
			await act(async () => {
				await queryClient.invalidateQueries({
					queryKey: adminListUsersInfiniteQueryKey({ query: { size: 25 } }),
					exact: true,
				});
			});
		};
		response = HttpResponse.json(
			{ status: 403, detail: "Account read unavailable." },
			{ status: 403 },
		);
		await refresh();
		await screen.findByText("You do not have access to accounts");
		// A dialog whose target is cleared stays mounted until its exit transition ends.
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		expect
			.soft(screen.queryByText("Showing 1 account"), "No stale loaded count after 403")
			.toBeNull();
		expect
			.soft(screen.queryByText("lifecycle-ada@example.com"), "No refused email after 403")
			.toBeNull();
		expect
			.soft(screen.queryByRole("alertdialog"), "No refused account action after 403")
			.toBeNull();
		expect
			.soft(screen.queryByText("Lifecycle Ada"), "No refused account identity after 403")
			.toBeNull();
		response = HttpResponse.json(
			{ status: 503, detail: "Account read unavailable." },
			{ status: 503 },
		);
		await refresh();
		await screen.findByText("We could not load accounts");
		expect
			.soft(screen.queryByText("Showing 1 account"), "No stale loaded count after 503")
			.toBeNull();
		expect
			.soft(screen.queryByText("lifecycle-ada@example.com"), "No refused email after 503")
			.toBeNull();
		expect
			.soft(screen.queryByRole("alertdialog"), "No refused account action after 503")
			.toBeNull();
		expect
			.soft(screen.queryByText("Lifecycle Ada"), "No refused account identity after 503")
			.toBeNull();
		response = HttpResponse.json(accountPage([freshAccount]));
		await refresh();
		await screen.findByText("lifecycle-grace@example.com");
		expect
			.soft(screen.queryByText("lifecycle-ada@example.com"), "No refused email after 200")
			.toBeNull();
		expect
			.soft(screen.queryByRole("alertdialog"), "No refused account action after 200")
			.toBeNull();
		expect
			.soft(screen.queryByText("Lifecycle Ada"), "No refused account identity after 200")
			.toBeNull();

		expect(reads).toStrictEqual([
			{ page: 0, status: 200 },
			{ page: 0, status: 403 },
			{ page: 0, status: 503 },
			{ page: 0, status: 200 },
		]);
		expect(mutations).toBe(0);
	});
});

/** Answers the first users read with each status in turn, after a healthy admin layout. */
function serveFirstReads(statuses: readonly number[], account: AdminAccountView) {
	const reads: number[] = [];
	server.use(
		http.get("*/admin/settings/silent-mode", () =>
			HttpResponse.json({ etag: "1", engaged: false } satisfies SilentMode),
		),
		http.get("*/admin/users", () => {
			const status = statuses[reads.length] ?? 200;
			reads.push(status);
			return status === 200
				? HttpResponse.json(accountPage([account]))
				: HttpResponse.json({ status, detail: "Account read unavailable." }, { status });
		}),
	);
	return reads;
}

const coldAccount = {
	id: 900,
	displayName: "Cold Grace",
	primaryEmail: "cold-grace@example.com",
	appRole: "USER",
	organizationAdmin: false,
	status: "ACTIVE",
} satisfies AdminAccountView;

describe("instance users first read", () => {
	it("explains a refused first read without offering a retry or a table", async () => {
		const reads = serveFirstReads([403], coldAccount);
		renderRouteAt("/admin/users");

		await screen.findByText("You do not have access to accounts", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByRole("button", { name: "Retry" })).toBeNull();
		expect(screen.queryByText(/reload the page/iu)).toBeNull();
		expect(screen.queryByRole("table", { name: "Accounts" })).toBeNull();
		expect(screen.queryByText(/^Showing /u)).toBeNull();
		expect(reads).toStrictEqual([403]);
	});

	it("offers Retry after an outage on the first read and lists the users it then reads", async () => {
		const reads = serveFirstReads([503], coldAccount);
		renderRouteAt("/admin/users");

		await screen.findByText("We could not load accounts", {}, ROUTE_RENDER_WAIT);
		expect(screen.queryByText(/reload the page/iu)).toBeNull();
		expect(screen.queryByText(/^Showing /u)).toBeNull();
		expect(reads).toStrictEqual([503]);
		await userEvent.setup().click(screen.getByRole("button", { name: "Retry" }));

		const table = await screen.findByRole("table", { name: "Accounts" });
		await within(table).findByText("cold-grace@example.com");
		screen.getByText("Showing 1 account");
		expect(screen.queryByText("We could not load accounts")).toBeNull();
		expect(reads).toStrictEqual([503, 200]);
	});
});
