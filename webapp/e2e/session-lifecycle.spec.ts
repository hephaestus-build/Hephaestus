import { randomUUID } from "node:crypto";

import type {
	APIRequestContext,
	APIResponse,
	BrowserContext,
	Locator,
	Page,
} from "@playwright/test";
import { z } from "zod";

import { accountRow, expect, loginAsDevAdmin, test } from "./fixtures";
import { E2E_API_URL, E2E_BASE_URL } from "./urls.ts";

/** A page that needs a sign-in and no workspace, with the sidebar in reach. */
const ACCOUNT_PAGE = "/our-work";

const userSchema = z.looseObject({ accessTokenExpiresAt: z.number() });

async function statusOf(request: Promise<APIResponse>) {
	const response = await request;
	return response.status();
}

async function jsonOf(request: Promise<APIResponse>): Promise<unknown> {
	const response = await request;
	return response.json();
}

async function accessCookie(context: BrowserContext, name = "HEPHAESTUS_AT") {
	const cookies = await context.cookies(E2E_BASE_URL);
	const cookie = cookies.find((value) => value.name === name);
	expect(cookie, "dev login must issue an HttpOnly access cookie").toBeDefined();
	if (!cookie) {
		throw new Error("Missing session cookie");
	}
	return cookie;
}

async function waitForRefresh(page: Page, status: number) {
	return page.waitForResponse(
		(response) => response.url().endsWith("/auth/refresh") && response.status() === status,
	);
}

async function waitForIdentity(page: Page) {
	return page.waitForResponse(
		(response) => response.url().endsWith("/user") && response.status() === 200,
	);
}

// Advance only the SPA schedule; JWT expiry and revocation use the server clock.
async function shortenRenewalDeadline(page: Page) {
	await page.route(
		"**/user",
		async (route) => {
			const response = await route.fetch();
			const user = userSchema.parse(await response.json());
			await route.fulfill({
				response,
				json: { ...user, accessTokenExpiresAt: Math.floor(Date.now() / 1000) + 120 },
			});
		},
		{ times: 1 },
	);
}

async function scheduleRenewal(page: Page) {
	await shortenRenewalDeadline(page);
	await page.goto(ACCOUNT_PAGE);
	await expect(
		page.getByRole("heading", { name: "Goals and preferences", exact: true }),
	).toBeVisible();
}

async function holdRenewal(context: BrowserContext, request: APIRequestContext) {
	const processed = Promise.withResolvers<undefined>();
	const release = Promise.withResolvers<undefined>();
	let held = false;
	// The route stays for the whole test, and a later renewal passes through. Removing a route turns
	// request interception off, and Playwright loses a request that a tab sends during that change: the
	// identity reads that follow the held renewal at once would never reach `waitForResponse`.
	await context.route("**/auth/refresh", async (route) => {
		if (held) {
			await route.fallback();
			return;
		}
		held = true;
		// The isolated API context holds Set-Cookie back from the browser until fulfillment.
		const response = await request.fetch(route.request());
		expect(response.status()).toBe(204);
		processed.resolve(undefined);
		await release.promise;
		await route.fulfill({ response });
	});
	return {
		processed: processed.promise,
		release: () => {
			release.resolve(undefined);
		},
	};
}

test("a session persists across browser contexts with a full-day cookie lifetime", async ({
	page,
	browser,
	context,
}) => {
	await loginAsDevAdmin(page, "session-lifecycle");
	const cookie = await accessCookie(context);
	expect(cookie.httpOnly).toBe(true);
	expect(cookie.sameSite).toBe("Lax");
	expect(cookie.path).toBe("/");
	expect(cookie.expires - Date.now() / 1000).toBeGreaterThan(23 * 60 * 60);
	const restored = await browser.newContext({ storageState: await context.storageState() });
	try {
		const response = await restored.request.get(`${E2E_API_URL}/user`);
		expect(response.status()).toBe(200);
	} finally {
		await restored.close();
	}
});

test("two tabs renew without losing their shared session and old tokens stay revoked", async ({
	page,
	context,
	request,
}) => {
	await context.clock.install();
	await loginAsDevAdmin(page, "session-tabs");
	const oldCookie = await accessCookie(context);
	const other = await context.newPage();
	await Promise.all([scheduleRenewal(page), scheduleRenewal(other)]);
	const held = await holdRenewal(context, request);
	const requests: string[] = [];
	context.on("request", (outgoing) => {
		requests.push(outgoing.url());
	});
	const identities = [waitForIdentity(page), waitForIdentity(other)];
	try {
		// Playwright's clock covers both tabs; either tab can acquire the cookie lock first.
		await context.clock.fastForward(61_000);
		await held.processed;
	} finally {
		held.release();
	}
	await Promise.all(identities);
	expect(requests.filter((url) => url.endsWith("/auth/refresh"))).toHaveLength(1);
	const renewedCookie = await accessCookie(context);
	const cookieChanged = renewedCookie.value !== oldCookie.value;
	expect(cookieChanged).toBe(true);
	expect(await statusOf(context.request.get(`${E2E_API_URL}/user`))).toBe(200);
	expect(
		await statusOf(
			context.request.get(`${E2E_API_URL}/user`, {
				headers: { Cookie: `${oldCookie.name}=${oldCookie.value}` },
			}),
		),
	).toBe(401);
	await Promise.all([page.reload(), other.reload()]);
	await expect(page).toHaveURL((url) => url.pathname === ACCOUNT_PAGE);
	await expect(other).toHaveURL((url) => url.pathname === ACCOUNT_PAGE);
});

// Observe the original nodes before navigation replaces the document. A detached node cannot
// remain visible or receive focus. The other tab can read the result even if the reload completes.
async function recordAtUnload(locator: Locator, key: string) {
	await locator.evaluate((node, storageKey) => {
		window.addEventListener(
			"beforeunload",
			() => {
				localStorage.setItem(storageKey, node.isConnected ? "attached" : "detached");
			},
			{ once: true },
		);
	}, key);
}

test("an account switch removes cached identity and unsaved edits before reload", async ({
	page,
	context,
}) => {
	await context.clock.install();
	// The draft lies in a workspace, so the first person is the admin of the seeded one.
	await loginAsDevAdmin(page);
	await shortenRenewalDeadline(page);
	await page.goto("/w/e2e/admin/learning/activities");
	const account = accountRow(page);
	await expect(account).toBeVisible();
	await recordAtUnload(account, "old-account");
	const saved = `Session ${randomUUID().slice(0, 8)}`;
	await page.getByRole("button", { name: "New activity" }).click();
	const activityDialog = page.getByRole("dialog", { name: "New activity" });
	await activityDialog.getByRole("textbox", { name: "Name" }).fill(saved);
	await activityDialog.getByRole("button", { name: "Create activity" }).click();
	await expect(activityDialog).toBeHidden();
	const name = page.getByRole("textbox", { name: /^Name/u });
	await expect(name).toHaveValue(saved);
	await name.fill("Private draft");
	await expect(name).toBeFocused();
	await recordAtUnload(name, "old-draft");

	const other = await context.newPage();
	await other.goto(ACCOUNT_PAGE);
	await accountRow(other).click();
	await other.getByRole("menuitem", { name: "Sign out", exact: true }).click();
	await other.waitForURL((url) => url.pathname === "/");
	await loginAsDevAdmin(other, "bob-session");

	const dismissed: string[] = [];
	page.on("dialog", async (dialog) => {
		dismissed.push(dialog.type());
		await dialog.dismiss();
	});
	const renewed = waitForRefresh(page, 204);
	const identity = waitForIdentity(page);
	await page.bringToFront();
	await context.clock.fastForward(61_000);
	await Promise.all([renewed, identity]);
	await expect
		.poll(async () =>
			other.evaluate(() => [
				localStorage.getItem("old-account"),
				localStorage.getItem("old-draft"),
			]),
		)
		.toEqual(["detached", "detached"]);
	expect(dismissed).toEqual([]);
	await expect(accountRow(page, "bob-session")).toBeAttached();
	// The next person is not a member, so the same address shows them nothing of the workspace.
	await expect(page.getByRole("heading", { name: "We could not find this page" })).toBeVisible();
	await expect(name).toBeHidden();
});

test("a temporary renewal outage preserves the page and later activity recovers", async ({
	page,
	context,
}) => {
	await context.clock.install();
	await loginAsDevAdmin(page, "session-outage");
	await page.route("**/auth/refresh", async (route) => route.fulfill({ status: 503 }), {
		times: 1,
	});
	await scheduleRenewal(page);
	const failed = waitForRefresh(page, 503);
	await page.clock.fastForward(61_000);
	await failed;
	await expect(page).toHaveURL((url) => url.pathname === ACCOUNT_PAGE);
	expect(await statusOf(context.request.get(`${E2E_API_URL}/user`))).toBe(200);
	const renewed = waitForRefresh(page, 204);
	await page.clock.fastForward(11_000);
	await page.mouse.click(5, 5);
	await renewed;
	await expect(page).toHaveURL((url) => url.pathname === ACCOUNT_PAGE);
	expect(await statusOf(context.request.get(`${E2E_API_URL}/user`))).toBe(200);
});

test("logout requires CSRF protection and revoked sessions cannot renew", async ({
	page,
	context,
}) => {
	await context.clock.install();
	await loginAsDevAdmin(page, "session-logout");
	const signedInCookie = await accessCookie(context);
	await scheduleRenewal(page);
	expect(await statusOf(context.request.post(`${E2E_API_URL}/auth/logout`))).toBe(403);
	expect(await statusOf(context.request.get(`${E2E_API_URL}/user`))).toBe(200);
	const csrf = await accessCookie(context, "XSRF-TOKEN");
	const headers = { "X-XSRF-TOKEN": decodeURIComponent(csrf.value) };
	expect(await statusOf(context.request.post(`${E2E_API_URL}/auth/logout`, { headers }))).toBe(204);
	expect(
		await statusOf(
			context.request.get(`${E2E_API_URL}/user`, {
				headers: { Cookie: `${signedInCookie.name}=${signedInCookie.value}` },
			}),
		),
	).toBe(401);
	expect(
		await statusOf(
			context.request.get(`${E2E_API_URL}/identity-providers`, {
				headers: { Cookie: `${signedInCookie.name}=${signedInCookie.value}` },
			}),
		),
	).toBe(200);
	const renewalCsrf = await accessCookie(context, "XSRF-TOKEN");
	expect(
		await statusOf(
			context.request.post(`${E2E_API_URL}/auth/refresh`, {
				headers: { "X-XSRF-TOKEN": decodeURIComponent(renewalCsrf.value) },
			}),
		),
	).toBe(401);
	await page.clock.fastForward(61_000);
	await expect(page).toHaveURL(/\/login/u);
});

test("signing out in another tab cannot be undone by a delayed renewal response", async ({
	page,
	context,
	request,
}) => {
	await context.clock.install();
	await loginAsDevAdmin(page, "session-logout-race");
	const held = await holdRenewal(context, request);
	await scheduleRenewal(page);
	const other = await context.newPage();
	await other.goto(ACCOUNT_PAGE);
	await expect(
		other.getByRole("heading", { name: "Goals and preferences", exact: true }),
	).toBeVisible();
	await page.clock.fastForward(61_000);
	await held.processed;
	try {
		await accountRow(other, "session-logout-race").click();
		await other.getByRole("menuitem", { name: "Sign out", exact: true }).click();
	} finally {
		held.release();
	}
	await expect(other).toHaveURL((url) => url.pathname === "/");
	expect(await statusOf(context.request.get(`${E2E_API_URL}/user`))).toBe(401);
});

test("failed sign-out reports the failure and allows a successful retry", async ({
	page,
	context,
}) => {
	await loginAsDevAdmin(page, "session-logout-retry");
	await page.goto(ACCOUNT_PAGE);
	await page.route("**/auth/logout", async (route) => route.fulfill({ status: 503 }), { times: 1 });
	await accountRow(page, "session-logout-retry").click();
	await page.getByRole("menuitem", { name: "Sign out", exact: true }).click();
	await expect(
		page.getByText("We could not confirm that you signed out. Try again."),
	).toBeVisible();
	await expect(page).toHaveURL((url) => url.pathname === ACCOUNT_PAGE);
	expect(await statusOf(context.request.get(`${E2E_API_URL}/user`))).toBe(200);
	await accountRow(page, "session-logout-retry").click();
	await page.getByRole("menuitem", { name: "Sign out", exact: true }).click();
	await expect(page).toHaveURL((url) => url.pathname === "/");
	expect(await statusOf(context.request.get(`${E2E_API_URL}/user`))).toBe(401);
});

test("a cold identity outage shows the existing retry screen instead of signing out", async ({
	page,
}) => {
	await loginAsDevAdmin(page, "session-cold-outage");
	await page.route("**/user", async (route) => route.fulfill({ status: 503 }));
	await page.goto(ACCOUNT_PAGE);
	await expect(
		page.getByRole("heading", { name: "Couldn’t load this page", exact: true }),
	).toBeVisible();
	await expect(page).toHaveURL((url) => url.pathname === ACCOUNT_PAGE);
	await page.unroute("**/user");
	await page.getByRole("button", { name: "Retry", exact: true }).click();
	await expect(
		page.getByRole("heading", { name: "Goals and preferences", exact: true }),
	).toBeVisible();
});

async function postRetiredEndpoint(page: Page, context: BrowserContext, path: string) {
	await loginAsDevAdmin(page, "session-administrator");
	const administrator = z
		.object({ id: z.number() })
		.parse(await jsonOf(context.request.get(`${E2E_API_URL}/user`)));
	const csrf = await accessCookie(context, "XSRF-TOKEN");
	const response = await context.request.post(`${E2E_API_URL}${path}`, {
		headers: { "X-XSRF-TOKEN": decodeURIComponent(csrf.value) },
		data: { targetAccountId: administrator.id, reason: "Retired endpoint regression" },
	});
	const signedIn = z
		.object({ id: z.number() })
		.parse(await jsonOf(context.request.get(`${E2E_API_URL}/user`)));
	return { status: response.status(), administratorId: administrator.id, signedInId: signedIn.id };
}

test("the retired impersonate endpoint cannot switch the signed-in account", async ({
	page,
	context,
}) => {
	const result = await postRetiredEndpoint(page, context, "/auth/impersonate");
	expect(result.status).toBe(404);
	expect(result.signedInId).toBe(result.administratorId);
});

test("the retired impersonate-exit endpoint cannot switch the signed-in account", async ({
	page,
	context,
}) => {
	const result = await postRetiredEndpoint(page, context, "/auth/impersonate:exit");
	expect(result.status).toBe(404);
	expect(result.signedInId).toBe(result.administratorId);
});
