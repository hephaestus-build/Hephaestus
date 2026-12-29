/**
 * The four pages where a person decides about access to their account: the terms, an MCP client's request, an editor's
 * pairing request, and the passkey check. Each decision is made and refused by keyboard alone, and each page is walked
 * at the full width and at 320 CSS pixels, where the names that other people choose are at their longest.
 *
 * The answers come from the real server. A route answers only what this server cannot give on demand: a research
 * organization, a client that waits for consent, and a refusal, a limit or a failure.
 *
 * Tab reaches a group of radio buttons once and the arrow keys choose in it, as the ARIA Authoring Practices describe.
 */
import { randomUUID } from "node:crypto";

import type { BrowserContext, Page, Route } from "@playwright/test";
import { z } from "zod";

import type { ConsentStatus, McpConsentRequest } from "@/api/types.gen";
import { problemType, type ProblemTypeSlug } from "@/lib/problem-detail";

import { expect, loginAsDevAdmin, test } from "./fixtures.ts";
import { expectFits, expectTabOrder, tabTo } from "./keyboard.ts";
import { startPairing } from "./pairing.ts";
import { answerGetStarted } from "./screenshots/first-visit.ts";
import { settled } from "./screenshots/settled.ts";
import { E2E_API_URL } from "./urls.ts";

const DESKTOP = { width: 1280, height: 720 };
const PHONE = { width: 320, height: 640 };

test.use({ colorScheme: "light", reducedMotion: "reduce", viewport: DESKTOP });

test.beforeEach(async ({ context }) => answerGetStarted(context, { hidden: true }));

test.afterEach(async ({ context }) => context.unrouteAll({ behavior: "ignoreErrors" }));

async function problem(
	route: Route,
	status: number,
	{
		type,
		headers,
		...more
	}: { type?: ProblemTypeSlug; headers?: Record<string, string>; maxAgeSeconds?: number } = {},
) {
	await route.fulfill({
		status,
		headers,
		contentType: "application/problem+json",
		body: JSON.stringify({
			...(type !== undefined && { type: problemType(type) }),
			title: "Refused by the test",
			status,
			...more,
		}),
	});
}

/** Holds the page at each width while `check` runs, then goes back to the full width. */
async function atEachWidth(page: Page, check: () => Promise<void>) {
	for (const size of [PHONE, DESKTOP]) {
		await test.step(`${size.width} CSS pixels`, async () => {
			await page.setViewportSize(size);
			await expectFits(page);
			await check();
		});
	}
}

/** They end each of these pages. */
function legalLinks(page: Page) {
	const links = page.getByRole("navigation", { name: "Legal" }).getByRole("link");
	return ["Privacy", "Imprint", "Accessibility"].map((name) => links.filter({ hasText: name }));
}

function consentControls(page: Page) {
	const main = page.getByRole("main");
	return {
		terms: main.getByRole("checkbox", { name: "I accept the terms of use" }),
		details: main.getByRole("button", { name: "What this means" }),
		yes: main.getByRole("radio", { name: "Yes, allow research use" }),
		no: main.getByRole("radio", { name: "No, keep my data out of research" }),
		save: main.getByRole("button", { name: "Save and continue" }),
		signOut: main.getByRole("button", { name: "Sign out" }),
	};
}

async function answerBoth(page: Page) {
	const { terms, yes, no } = consentControls(page);
	await tabTo(page, terms);
	await page.keyboard.press("Space");
	await expect(terms).toBeChecked();
	await tabTo(page, yes);
	await page.keyboard.press("ArrowDown");
	await expect(no).toBeChecked();
}

test.describe("terms and consent", () => {
	const consentSchema = z.object({
		completed: z.boolean(),
		noticeVersion: z.string(),
		participateInResearch: z.boolean(),
	});
	const LONG_ORGANIZATION = "Forschungsgemeinschaft".repeat(3);

	/** Signs a new person in by keyboard, up to the terms. `shown` changes what the server says about them. */
	async function firstSignIn(page: Page, shown: Partial<ConsentStatus>) {
		await page.route(`${E2E_API_URL}/user/consent`, async (route) => {
			if (route.request().method() !== "GET") {
				return route.fallback();
			}
			const response = await route.fetch();
			const status = consentSchema.parse(await response.json());
			return route.fulfill({ response, json: { ...status, ...shown } });
		});
		await page.goto("/login");
		await tabTo(page, page.getByPlaceholder("username"));
		await page.keyboard.type(`access-${randomUUID().slice(0, 8)}`);
		await page.keyboard.press("Enter");
		await expect(page.getByRole("heading", { level: 1, name: "Get set up" })).toBeVisible();
		await settled(page);
	}

	test("a person reads, answers no to research, and saves after a failure", async ({ page }) => {
		await firstSignIn(page, { researchOrganization: LONG_ORGANIZATION });
		const { terms, details, yes, no, save, signOut } = consentControls(page);
		const facts = page.getByRole("main").getByRole("link", { name: /^privacy notice/u });

		await test.step("the order before an answer", async () => {
			await atEachWidth(page, async () => {
				await expect(save).toBeDisabled();
				await expectTabOrder(page, [
					facts.first(),
					terms,
					details,
					yes,
					signOut,
					...legalLinks(page),
				]);
			});
		});
		await test.step("the details open and close", async () => {
			await tabTo(page, details);
			await page.keyboard.press("Enter");
			await expect(details).toHaveAttribute("aria-expanded", "true");
			await page.setViewportSize(PHONE);
			await expectFits(page);
			await page.setViewportSize(DESKTOP);
			await page.keyboard.press("Space");
			await expect(details).toHaveAttribute("aria-expanded", "false");
			await expect(details).toBeFocused();
		});

		await page.getByRole("link", { name: "Skip to main content" }).focus();
		await answerBoth(page);
		await test.step("the order after the answers", async () => {
			await atEachWidth(page, async () =>
				expectTabOrder(page, [
					facts.first(),
					terms,
					details,
					no,
					save,
					signOut,
					...legalLinks(page),
				]),
			);
		});

		await tabTo(page, save);
		await test.step("a failed save keeps the answers and the focus", async () => {
			await page.route(`${E2E_API_URL}/user/consent`, async (route) =>
				route.request().method() === "PUT" ? problem(route, 503) : route.fallback(),
			);
			await page.keyboard.press("Enter");
			// Outside the main content, UI SDK keeps an empty alert of its own for announcements.
			await expect(page.getByRole("main").getByRole("alert")).toContainText(
				"Your answers were not saved",
			);
			await expect(save).toBeFocused();
			await expect(terms).toBeChecked();
			await expect(no).toBeChecked();
		});
		await test.step("the next save sends the answers and focuses the next page", async () => {
			const sent: unknown[] = [];
			await page.route(`${E2E_API_URL}/user/consent`, async (route) => {
				if (route.request().method() !== "PUT") {
					return route.fallback();
				}
				const body: unknown = route.request().postDataJSON();
				sent.push(body);
				// This server runs no research program, so it takes the terms alone.
				const { noticeVersion } = z.object({ noticeVersion: z.string() }).parse(body);
				return route.continue({ postData: JSON.stringify({ noticeVersion, termsAccepted: true }) });
			});
			await page.keyboard.press("Enter");
			await expect(page).not.toHaveTitle("Terms and consent · Hephaestus");
			await expect(page.getByRole("main")).toBeFocused();
			expect(sent).toEqual([
				expect.objectContaining({
					termsAccepted: true,
					participateInResearch: false,
					researchOrganization: LONG_ORGANIZATION,
				}),
			]);
		});
	});

	for (const [change, shown, next] of [
		["the research organization", { researchOrganization: "Another institute" }, "checkbox"],
		["the terms", { noticeVersion: "2099-01-01" }, "button"],
	] as const) {
		test(`a save that meets a change of ${change} keeps focus on the page`, async ({ page }) => {
			const consent: Partial<ConsentStatus> = { researchOrganization: "An institute" };
			await firstSignIn(page, consent);
			await answerBoth(page);
			await page.route(`${E2E_API_URL}/user/consent`, async (route) => {
				if (route.request().method() !== "PUT") {
					return route.fallback();
				}
				Object.assign(consent, shown);
				return problem(route, 409);
			});
			const { save, terms } = consentControls(page);
			await tabTo(page, save);
			await page.keyboard.press("Enter");
			const main = page.getByRole("main");
			await expect(main).toBeFocused();
			await page.setViewportSize(PHONE);
			await expectFits(page);
			if (next === "button") {
				// The new terms need a new document, so the page offers only that.
				const reload = main.getByRole("button", { name: "Reload" });
				await tabTo(page, reload);
				await page.keyboard.press("Enter");
				await expect(page.getByRole("heading", { level: 1, name: "Get set up" })).toBeVisible();
			} else {
				await expect(terms).not.toBeChecked();
				await expect(save).toBeDisabled();
				await tabTo(page, terms);
			}
		});
	}

	test("a person refuses the terms and signs out", async ({ page }) => {
		await firstSignIn(page, {});
		const { signOut } = consentControls(page);
		await tabTo(page, signOut);
		await page.keyboard.press("Enter");
		// The terms already show the address "/", so that address does not tell that the sign-out is done.
		await expect(
			page.getByRole("heading", { level: 1, name: "Sign in to Hephaestus" }),
		).toBeVisible();
		const account = await page.request.get(`${E2E_API_URL}/user/consent`);
		expect(account.status()).toBe(401);
	});

	test("the setup loads again from the keyboard after a failed read", async ({ page }) => {
		let fails = true;
		await firstSignIn(page, {});
		await page.route(`${E2E_API_URL}/user/consent`, async (route) =>
			fails ? problem(route, 503) : route.fallback(),
		);
		await page.reload();
		const main = page.getByRole("main");
		const retry = main.getByRole("button", { name: "Retry", exact: true });
		// The client first repeats the read three times by itself, and the button says "Retrying…" until then.
		await expect(retry).toBeVisible({ timeout: 20_000 });
		await tabTo(page, retry);
		fails = false;
		await page.keyboard.press("Enter");
		await expect(consentControls(page).terms).toBeVisible();
		await expect(main).toBeFocused();
	});
});

/** A device that holds passkeys and verifies its user, until a test makes its verification fail. */
async function passkeyDevice(context: BrowserContext, page: Page) {
	const cdp = await context.newCDPSession(page);
	await cdp.send("WebAuthn.enable", { enableUI: false });
	const { authenticatorId } = await cdp.send("WebAuthn.addVirtualAuthenticator", {
		options: {
			protocol: "ctap2",
			transport: "internal",
			hasResidentKey: true,
			hasUserVerification: true,
			isUserVerified: true,
			automaticPresenceSimulation: true,
		},
	});
	return {
		/** While true, the device signs without the proof that it verified its user, which the server refuses. */
		failVerification: async (isBadUV: boolean) => {
			await cdp.send("WebAuthn.setResponseOverrideBits", { authenticatorId, isBadUV });
		},
	};
}

test.describe("passkey check", () => {
	test("a person adds a passkey, meets a failed check, and confirms", async ({ page, context }) => {
		test.setTimeout(120_000);
		const device = await passkeyDevice(context, page);
		await loginAsDevAdmin(page, `access-${randomUUID()}`);
		const main = page.getByRole("main");
		const notNow = main.getByRole("button", { name: "Not now" });

		let fails = true;
		await page.route(`${E2E_API_URL}/user/passkeys`, async (route) =>
			fails && route.request().method() === "GET" ? problem(route, 400) : route.fallback(),
		);
		await page.goto("/verify-passkey?returnTo=%2Fproduct-feedback");
		await test.step("a failed read", async () => {
			const retry = main.getByRole("button", { name: "Retry" });
			await expect(retry).toBeVisible();
			await atEachWidth(page, async () =>
				expectTabOrder(page, [retry, notNow, ...legalLinks(page)]),
			);
			await tabTo(page, retry);
			fails = false;
			await page.keyboard.press("Enter");
			await expect(main).toBeFocused();
		});
		await test.step("adding a passkey", async () => {
			const add = main.getByRole("button", { name: "Add passkey" });
			await atEachWidth(page, async () => expectTabOrder(page, [add, notNow, ...legalLinks(page)]));
			await tabTo(page, add);
			await page.keyboard.press("Enter");
		});
		const confirm = main.getByRole("button", { name: "Confirm with passkey" });
		await expect(confirm).toBeFocused();
		const help = main.getByText("Cannot use your passkey?");
		await atEachWidth(page, async () =>
			expectTabOrder(page, [confirm, notNow, help, ...legalLinks(page)]),
		);

		await test.step("the way out for a lost passkey opens from the keyboard", async () => {
			await tabTo(page, help);
			await page.keyboard.press("Enter");
			const settings = main.getByRole("link", { name: "Open passkey settings" });
			await atEachWidth(page, async () =>
				expectTabOrder(page, [confirm, notNow, help, settings, ...legalLinks(page)]),
			);
		});
		await test.step("a refused check keeps focus on the button that repeats it", async () => {
			await device.failVerification(true);
			await tabTo(page, confirm);
			await page.keyboard.press("Enter");
			await expect(main.getByText("Not confirmed yet")).toBeVisible();
			await expect(confirm).toBeFocused();
			await page.setViewportSize(PHONE);
			await expectFits(page);
		});
		await test.step("the check passes and focuses the page it was asked for", async () => {
			await device.failVerification(false);
			await page.keyboard.press("Enter");
			await expect(page).toHaveURL((url) => url.pathname === "/product-feedback");
			await expect(main).toBeFocused();
		});
	});

	test("a person leaves without a check", async ({ page, context, adminSession }) => {
		await context.addCookies(adminSession.cookies);
		await page.goto("/verify-passkey?returnTo=%2Fw%2Fe2e%2Fadmin%2Fmembers");
		const main = page.getByRole("main");
		const notNow = main.getByRole("button", { name: "Not now" });
		await expect(notNow).toBeVisible();
		await tabTo(page, notNow);
		await page.keyboard.press("Enter");
		await expect(page).not.toHaveTitle("Confirm with a passkey · Hephaestus");
		await expect(page).not.toHaveURL((url) => url.pathname.includes("/admin/"));
		await expect(main).toBeFocused();
	});
});

/** The read checkbox is disabled while change is selected. Its details are still available. */
function permissionControls(page: Page) {
	const main = page.getByRole("main");
	return [
		main.getByRole("button", { name: "Details about this connection", exact: true }),
		main.getByRole("button", { name: "Details for Read practices and reviews" }),
		main.getByRole("checkbox", { name: "Change practices" }),
		main.getByRole("button", { name: "Details for Change practices" }),
	];
}

test.describe("MCP client", () => {
	const REQUEST = "8a1f6c3e-2b47-4d55-9f0e-1c2d3e4f5a6b";
	const REQUEST_URL = `${E2E_API_URL}/mcp/oauth/requests/${REQUEST}`;
	const CALLBACK = "https://client.example/callback";

	const request: McpConsentRequest = {
		id: REQUEST,
		clientHost: `${"agent-".repeat(9)}client.example`,
		clientName: "Client".repeat(16),
		redirectHost: `${"callback-".repeat(6)}client.example`,
		loopbackRedirect: true,
		workspaceSlug: "e2e",
		workspaceName: "Practice".repeat(10),
		scopes: ["practices:read", "practices:write"],
		currentScopes: [],
		passkeyRequired: false,
	};

	/** A client that waits for the answer. The answers and the address that they lead to are recorded. */
	async function clientWaits(context: BrowserContext, shown: Partial<McpConsentRequest> = {}) {
		await context.route(REQUEST_URL, async (route) =>
			route.request().method() === "DELETE"
				? route.fulfill({ json: { redirectUri: `${CALLBACK}?error=access_denied` } })
				: route.fulfill({ json: { ...request, ...shown } }),
		);
		await context.route(`${REQUEST_URL}/approval`, async (route) =>
			route.fulfill({ json: { redirectUri: `${CALLBACK}?code=abc` } }),
		);
		await context.route(`${CALLBACK}?**`, async (route) =>
			route.fulfill({ contentType: "text/html", body: "<title>Client</title>" }),
		);
	}

	test("an admin allows a client after a failed read, a sign-in check and a failure", async ({
		page,
		context,
		adminSession,
	}) => {
		await context.addCookies(adminSession.cookies);
		await clientWaits(context);
		const main = page.getByRole("main");
		const allow = main.getByRole("button", { name: "Allow", exact: true });
		const deny = main.getByRole("button", { name: "Deny" });
		const permissions = permissionControls(page);
		const retry = main.getByRole("button", { name: "Retry" });

		await test.step("a failed read", async () => {
			await context.route(REQUEST_URL, async (route) => problem(route, 500), { times: 1 });
			await page.goto(`/mcp/authorize?request=${REQUEST}`);
			await tabTo(page, retry);
			await page.keyboard.press("Enter");
			await expect(allow).toBeVisible();
			await expect(main).toBeFocused();
		});
		await atEachWidth(page, async () =>
			expectTabOrder(page, [...permissions, allow, deny, ...legalLinks(page)]),
		);

		await test.step("a sign-in check closes on Escape and gives focus back", async () => {
			await context.route(
				`${REQUEST_URL}/approval`,
				async (route) => problem(route, 403, { type: "step-up-required", maxAgeSeconds: 300 }),
				{ times: 1 },
			);
			await tabTo(page, allow);
			await page.keyboard.press("Enter");
			const dialog = page.getByRole("dialog", { name: "Confirm access" });
			await expect(dialog).toBeVisible();
			await expect(dialog.locator(":focus")).toHaveCount(1);
			await page.keyboard.press("Escape");
			await expect(dialog).toBeHidden();
			await expect(allow).toBeFocused();
		});
		await test.step("an answer that fails leads back to the request", async () => {
			await context.route(`${REQUEST_URL}/approval`, async (route) => problem(route, 500), {
				times: 1,
			});
			await page.keyboard.press("Enter");
			await expect(retry).toBeVisible();
			await expect(main).toBeFocused();
			await tabTo(page, retry);
			await page.keyboard.press("Enter");
			await expect(allow).toBeVisible();
			await expect(main).toBeFocused();
		});
		await tabTo(page, allow);
		await page.keyboard.press("Space");
		await page.waitForURL(`${CALLBACK}?code=abc`);
	});

	test("an admin denies a request for another permission", async ({
		page,
		context,
		adminSession,
	}) => {
		await context.addCookies(adminSession.cookies);
		await clientWaits(context, { currentScopes: ["practices:read"] });
		await page.goto(`/mcp/authorize?request=${REQUEST}`);
		await expect(page.getByRole("checkbox", { name: "Change practices New" })).toBeVisible();
		const deny = page.getByRole("main").getByRole("button", { name: "Deny" });
		await expect(deny).toBeVisible();
		await tabTo(page, deny);
		await page.keyboard.press("Space");
		await page.waitForURL(`${CALLBACK}?error=access_denied`);
	});

	test("an admin adds the passkey that a workspace asks for, and confirms with it", async ({
		page,
		context,
	}) => {
		test.setTimeout(120_000);
		const device = await passkeyDevice(context, page);
		await loginAsDevAdmin(page, `access-${randomUUID()}`);
		await clientWaits(context, { passkeyRequired: true });
		const main = page.getByRole("main");
		const allow = main.getByRole("button", { name: "Allow with passkey" });
		const deny = main.getByRole("button", { name: "Deny" });
		const permissions = permissionControls(page);

		await test.step("without a passkey, the page leads to the settings", async () => {
			await page.goto(`/mcp/authorize?request=${REQUEST}`);
			const add = main.getByRole("button", { name: "Add a passkey" });
			await expect(add).toBeVisible();
			await atEachWidth(page, async () =>
				expectTabOrder(page, [...permissions, add, deny, ...legalLinks(page)]),
			);
			await tabTo(page, add);
			await page.keyboard.press("Enter");
			await expect(page).toHaveURL((url) => url.pathname === "/settings/security");
			await tabTo(page, page.getByRole("button", { name: "Add passkey" }));
			await page.keyboard.press("Enter");
			const name = page.getByRole("dialog", { name: "Add a passkey" }).getByLabel("Passkey name");
			await expect(name).toBeFocused();
			await page.keyboard.press("Enter");
			await expect(page.getByRole("button", { name: "Verify passkey" })).toBeVisible();
		});
		await test.step("a refused check keeps focus on the button that repeats it", async () => {
			await page.goto(`/mcp/authorize?request=${REQUEST}`);
			await expect(allow).toBeVisible();
			await atEachWidth(page, async () =>
				expectTabOrder(page, [...permissions, allow, deny, ...legalLinks(page)]),
			);
			await device.failVerification(true);
			await tabTo(page, allow);
			await page.keyboard.press("Enter");
			await expect(main.getByText("Passkey verification failed")).toBeVisible();
			await expect(allow).toBeFocused();
			await page.setViewportSize(PHONE);
			await expectFits(page);
		});
		await device.failVerification(false);
		await page.keyboard.press("Enter");
		await page.waitForURL(`${CALLBACK}?code=abc`);
	});
});

test.describe("editor pairing", () => {
	// The longest name that the server takes, as one word.
	const LONG_DEVICE = "W".repeat(64);

	test.beforeEach(async ({ context, adminSession }) => {
		await context.addCookies(adminSession.cookies);
	});

	/** Opens a new request of an editor. The page starts on the heading of the request. */
	async function openPairing(page: Page) {
		const { path, code } = await startPairing(LONG_DEVICE);
		await page.goto(path);
		const main = page.getByRole("main");
		await expect(main.getByRole("heading", { level: 2 })).toBeFocused();
		await settled(page);
		return {
			choices: main.getByRole("radio"),
			shown: main.getByRole("radio", { name: code }),
			approve: main.getByRole("button", { name: "Approve" }),
			decline: main.getByRole("button", { name: "Decline" }),
		};
	}

	test("a member waits out a limit and approves the code that the editor shows", async ({
		page,
	}) => {
		const { choices, shown, approve, decline } = await openPairing(page);
		await test.step("the order before a code is picked", async () => {
			await atEachWidth(page, async () => {
				await expect(approve).toBeDisabled();
				await expectTabOrder(page, [choices.first(), approve, decline, ...legalLinks(page)]);
			});
		});
		await tabTo(page, choices.first());
		await page.keyboard.press("Space");
		for (let step = 0; step < 3 && !(await shown.isChecked()); step += 1) {
			await page.keyboard.press("ArrowDown");
		}
		await expect(shown).toBeChecked();
		await atEachWidth(page, async () =>
			expectTabOrder(page, [shown, approve, decline, ...legalLinks(page)]),
		);

		await test.step("a limit refuses the answer and leaves focus on it", async () => {
			await page.route(
				/\/user\/host-pairings\/[^/]+\/approval$/u,
				async (route) =>
					problem(route, 429, { type: "attempt-limit", headers: { "Retry-After": "5" } }),
				{ times: 1 },
			);
			await tabTo(page, approve);
			await page.keyboard.press("Enter");
			await expect(page.getByText("Too many wrong codes")).toBeVisible();
			await expect(approve).toHaveAttribute("aria-disabled", "true");
			await expect(approve).toBeFocused();
			await page.setViewportSize(PHONE);
			await expectFits(page);
			// The page reads the request again after the limit and takes answers again.
			await expect(approve).not.toHaveAttribute("aria-disabled", "true", { timeout: 15_000 });
			await expect(approve).toBeFocused();
		});
		await page.keyboard.press("Enter");
		await expect(page.getByText("Request approved", { exact: true })).toBeFocused();
		await expectFits(page);
	});

	test("a member declines, after an answer that did not arrive", async ({ page }) => {
		const { decline } = await openPairing(page);
		await test.step("a failed answer opens the request again, on its heading", async () => {
			await page.route(
				/\/user\/host-pairings\/[^/]+\/refusal$/u,
				async (route) => problem(route, 503),
				{ times: 1 },
			);
			await tabTo(page, decline);
			await page.keyboard.press("Space");
			await expect(page.getByText("We could not send your answer")).toBeVisible();
			await expect(page.getByRole("main").getByRole("heading", { level: 2 })).toBeFocused();
		});
		await tabTo(page, decline);
		await page.keyboard.press("Enter");
		await expect(page.getByText("Request declined", { exact: true })).toBeFocused();
	});
});
