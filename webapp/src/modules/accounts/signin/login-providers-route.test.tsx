import type { QueryClient } from "@tanstack/react-query";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, beforeEach, describe, expect, it } from "vitest";

import { adminListLoginProvidersQueryKey } from "@/api/@tanstack/react-query.gen";
import type { LoginProviderView } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { problemType } from "@/lib/problem-detail";
import { server } from "@/mocks/server";
import { deferred } from "@/test/async";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/admin/login-providers"), ROUTE_RENDER_WAIT.timeout);

const NO_ACCOUNT = "No account signs in only with this provider.";

/** Answers the count that each confirmation asks for, and records the providers that it was asked for. */
function serveDependentAccounts(answer: () => Response | Promise<Response>) {
	const counted: unknown[] = [];
	server.use(
		http.get("*/admin/login-providers/:registrationId/dependent-accounts", async ({ params }) => {
			counted.push(params.registrationId);
			return answer();
		}),
	);
	return counted;
}

beforeEach(() => {
	serveDependentAccounts(() => HttpResponse.json({ count: 0 }));
});

function provider(registrationId: string, displayName: string): LoginProviderView {
	return {
		registrationId,
		displayName,
		type: "oidc",
		use: "SIGN_IN",
		baseUrl: `https://${registrationId}.example.test`,
		redirectUri: `https://app.example.test/login/oauth2/code/${registrationId}`,
		scopes: "openid profile",
		enabled: true,
		createdAt: new Date("2026-07-01T00:00:00Z"),
		updatedAt: new Date("2026-07-01T00:00:00Z"),
	};
}

function renderLoginProvidersRoute() {
	renderRouteAt("/admin/login-providers");
}

async function openDisable(name: string) {
	fireEvent.click(await screen.findByRole("switch", { name, checked: true }, ROUTE_RENDER_WAIT));
	return screen.findByRole("alertdialog", { name: `Disable provider “${name}”?` });
}

async function disable(name: string) {
	const confirm = await openDisable(name);
	await within(confirm).findByText(NO_ACCOUNT);
	fireEvent.click(within(confirm).getByRole("button", { name: "Disable provider" }));
	await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
}

describe("instance sign-in providers route", () => {
	it("keeps each provider's toggle pending independently when two run at once", async () => {
		const slowToggle = deferred();
		let slowToggleCalls = 0;
		const providers = [provider("github", "GitHub"), provider("gitlab", "GitLab")];
		server.use(
			http.get("*/admin/login-providers", () => HttpResponse.json(providers)),
			http.patch("*/admin/login-providers/github", async () => {
				slowToggleCalls += 1;
				await slowToggle.promise;
				return HttpResponse.json({ ...providers[0], enabled: false });
			}),
			http.patch("*/admin/login-providers/gitlab", () =>
				HttpResponse.json({ ...providers[1], enabled: false }),
			),
		);

		renderLoginProvidersRoute();

		await disable("GitHub");
		await waitFor(() => expect(slowToggleCalls).toBe(1));
		await disable("GitLab");
		await waitFor(() =>
			expect(
				screen.getByRole("switch", { name: "GitLab", checked: true }).getAttribute("aria-busy"),
			).toBeNull(),
		);

		expect(
			screen.getByRole("switch", { name: "GitHub", checked: true }).getAttribute("aria-busy"),
		).toBe("true");
		// Busy, and still focusable: a confirmation dismissed mid-delete returns focus to it.
		expect(
			screen.getByRole("button", { name: "Delete GitHub" }).getAttribute("aria-disabled"),
		).toBe("true");
		expect(screen.getByRole<HTMLButtonElement>("button", { name: "Delete GitLab" }).disabled).toBe(
			false,
		);

		slowToggle.resolve();
		await waitFor(() =>
			expect(
				screen.getByRole("switch", { name: "GitHub", checked: true }).getAttribute("aria-busy"),
			).toBeNull(),
		);
	});

	it("asks for a fresh sign-in when a provider change is refused, and recovers its own load failure", async () => {
		let changes = 0;
		server.use(
			http.get("*/admin/login-providers", () =>
				HttpResponse.json([provider("gitlab", "Team GitLab")]),
			),
			http.patch("*/admin/login-providers/gitlab", () => {
				changes += 1;
				return HttpResponse.json(
					{ status: 403, type: problemType("step-up-required"), maxAgeSeconds: 300 },
					{ status: 403 },
				);
			}),
			http.get("*/identity-providers", () => HttpResponse.json({}, { status: 503 })),
		);

		renderLoginProvidersRoute();
		await disable("Team GitLab");

		const confirm = await screen.findByRole("dialog", { name: "Confirm access" });
		const alert = await within(confirm).findByRole("alert");
		expect(alert.textContent).toContain("We could not load the sign-in options");

		server.use(
			http.get("*/identity-providers", () =>
				HttpResponse.json([
					{
						registrationId: "gitlab",
						serverId: 12,
						providerType: "GITLAB",
						use: "SIGN_IN",
						displayName: "Team GitLab",
						baseUrl: "https://gitlab.lrz.de",
					},
				]),
			),
		);
		fireEvent.click(within(confirm).getByRole("button", { name: "Retry" }));
		await expect(
			screen.findByRole("button", { name: "Continue with Team GitLab" }),
		).resolves.not.toBeNull();

		fireEvent.click(screen.getByRole("button", { name: "Close" }));
		await waitFor(() =>
			expect(screen.queryByRole("dialog", { name: "Confirm access" })).toBeNull(),
		);
		// The refused change is abandoned, not replayed, and the row still shows the server's state.
		expect(changes).toBe(1);
		expect(
			screen
				.getByRole("switch", { name: "Team GitLab", checked: true })
				.getAttribute("aria-checked"),
		).toBe("true");
	});
});

const github = {
	registrationId: "github",
	type: "GITHUB",
	use: "SIGN_IN",
	displayName: "GitHub",
	baseUrl: "https://github.com",
	redirectUri: "https://hephaestus.example.test/api/login/oauth2/code/github",
	scopes: "read:user user:email",
	enabled: true,
	seededFromEnv: false,
	createdAt: "2026-07-01T00:00:00Z",
	updatedAt: "2026-07-01T00:00:00Z",
} satisfies Wire<LoginProviderView>;

const acmeGitLab = {
	registrationId: "gitlab-acme",
	type: "GITLAB",
	use: "SIGN_IN",
	displayName: "ACME GitLab",
	baseUrl: "https://gitlab.acme.test",
	redirectUri: "https://hephaestus.example.test/api/login/oauth2/code/gitlab-acme",
	scopes: "read_user",
	enabled: true,
	seededFromEnv: false,
	createdAt: "2026-07-01T00:00:00Z",
	updatedAt: "2026-07-01T00:00:00Z",
} satisfies Wire<LoginProviderView>;

/** The server's own refusal body for a change that needs a recent sign-in. */
const STEP_UP_REQUIRED = {
	title: "Confirm access",
	status: 403,
	detail: "This action requires a recent sign-in. Sign in again to confirm access.",
	type: problemType("step-up-required"),
	maxAgeSeconds: 300,
};

interface ProviderWrite {
	method: string;
	path: string;
	body?: unknown;
}

async function recordWrite(writes: ProviderWrite[], request: Request) {
	const path = new URL(request.url).pathname.replace(/^.*(?=\/admin\/)/u, "");
	const body: unknown = request.method === "DELETE" ? undefined : await request.json();
	writes.push(
		body === undefined ? { method: request.method, path } : { method: request.method, path, body },
	);
}

/** Serves the provider list from whatever `answer` returns now, and records each status read. */
function serveProviderList(answer: () => Response) {
	const reads: number[] = [];
	server.use(
		http.get("*/admin/login-providers", () => {
			const response = answer();
			reads.push(response.status);
			return response;
		}),
	);
	return reads;
}

function refusal(status: number) {
	return HttpResponse.json(
		{ status, detail: "Sign-in providers are not available to you." },
		{ status },
	);
}

async function rereadProviders(queryClient: QueryClient) {
	await act(async () => {
		await queryClient.invalidateQueries({
			queryKey: adminListLoginProvidersQueryKey(),
			exact: true,
		});
	});
}

function fillCreateForm(form: HTMLElement, registrationId: string) {
	fireEvent.change(within(form).getByLabelText("Registration ID"), {
		target: { value: registrationId },
	});
	fireEvent.change(within(form).getByLabelText("Instance base URL"), {
		target: { value: `https://${registrationId}.example.test` },
	});
	fireEvent.change(within(form).getByLabelText("Client ID"), {
		target: { value: `${registrationId}-client` },
	});
	fireEvent.input(within(form).getByLabelText("Client secret"), {
		target: { value: `${registrationId}-secret` },
	});
}

/** A closing dialog stays mounted for its exit transition, so open is UI SDK's `data-open` state. */
function isOpen(name: string) {
	return screen.queryByRole("dialog", { name })?.dataset.open !== undefined;
}

async function openCreateForm() {
	fireEvent.click(screen.getByRole("button", { name: "Add provider" }));
	return screen.findByRole("dialog", { name: "Add sign-in provider" });
}

async function dismissForm(form: HTMLElement, name: string) {
	fireEvent.click(within(form).getByRole("button", { name: "Cancel" }));
	await waitFor(() => expect(screen.queryByRole("dialog", { name })).toBeNull());
}

const answerBothProviders = () => HttpResponse.json([github, acmeGitLab]);

describe("accounts that depend on a provider for sign-in", () => {
	it("skips the sign-in count for a provider that only connects accounts", async () => {
		serveProviderList(() =>
			HttpResponse.json([{ ...provider("docs", "Docs"), type: "DOCS", use: "LINK_ONLY" }]),
		);
		const counted = serveDependentAccounts(() => HttpResponse.json({ count: 0 }));
		renderRouteAt("/admin/login-providers");
		fireEvent.click(await screen.findByRole("button", { name: "Delete Docs" }, ROUTE_RENDER_WAIT));
		const dialog = await screen.findByRole("alertdialog", { name: "Delete provider “Docs”?" });
		expect(dialog.textContent).toContain(
			"People can no longer connect accounts with this provider.",
		);
		expect(
			within(dialog).getByRole<HTMLButtonElement>("button", { name: "Delete provider" }).disabled,
		).toBe(false);
		expect(counted).toStrictEqual([]);
	});

	it("keeps the warning if the server does not report how a provider is used", async () => {
		serveProviderList(() => HttpResponse.json([{ ...github, use: undefined }]));
		serveDependentAccounts(() => HttpResponse.json({ count: 7 }));
		renderLoginProvidersRoute();
		const dialog = await openDisable("GitHub");
		await within(dialog).findByText("7 accounts sign in only with this provider");
		expect(screen.queryByText("Connect only")).toBeNull();
	});

	it("are counted again for each confirmation, before a disable and before a delete", async () => {
		let count = 12;
		const writes: ProviderWrite[] = [];
		serveProviderList(answerBothProviders);
		const counted = serveDependentAccounts(() => HttpResponse.json({ count }));
		server.use(
			http.all("*/admin/login-providers/:registrationId", async ({ request }) => {
				await recordWrite(writes, request);
				return HttpResponse.json({ ...github, enabled: false });
			}),
		);

		renderLoginProvidersRoute();
		const first = await openDisable("GitHub");
		await within(first).findByText("12 accounts sign in only with this provider");
		fireEvent.click(within(first).getByRole("button", { name: "Cancel" }));
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());

		count = 5;
		const second = await openDisable("GitHub");
		await within(second).findByText("5 accounts sign in only with this provider");
		expect(writes, "Nothing is written before the admin confirms").toStrictEqual([]);
		fireEvent.click(within(second).getByRole("button", { name: "Disable provider" }));
		await waitFor(() => expect(writes).toHaveLength(1));
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());

		count = 2;
		fireEvent.click(await screen.findByRole("button", { name: "Delete ACME GitLab" }));
		const third = await screen.findByRole("alertdialog", {
			name: "Delete provider “ACME GitLab”?",
		});
		await within(third).findByText("2 accounts sign in only with this provider");
		expect(counted).toStrictEqual(["github", "github", "gitlab-acme"]);
		expect(writes).toStrictEqual([
			{ method: "PATCH", path: "/admin/login-providers/github", body: { enabled: false } },
		]);
	});

	it("stay on screen while the confirmation closes", async () => {
		serveProviderList(answerBothProviders);
		serveDependentAccounts(() => HttpResponse.json({ count: 12 }));
		renderLoginProvidersRoute();
		const confirm = await openDisable("GitHub");
		await within(confirm).findByText("12 accounts sign in only with this provider");

		const added: (string | null)[] = [];
		const observer = new MutationObserver((records) => {
			added.push(
				...records.flatMap(({ addedNodes }) => [...addedNodes].map((node) => node.textContent)),
			);
		});
		observer.observe(confirm, { childList: true, subtree: true });
		fireEvent.click(within(confirm).getByRole("button", { name: "Cancel" }));
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		observer.disconnect();
		expect(added.filter((text) => text?.startsWith("Counting") === true)).toStrictEqual([]);
	});

	it("hold the confirm while they are counted, and a failed count never reads as none", async () => {
		const answer = deferred<Response>();
		serveProviderList(answerBothProviders);
		serveDependentAccounts(async () => answer.promise);

		renderLoginProvidersRoute();
		const confirm = await openDisable("GitHub");
		const action = within(confirm).getByRole("button", { name: "Disable provider" });
		within(confirm).getByText(/^Counting the accounts/u);
		expect(action.getAttribute("aria-disabled")).toBe("true");
		expect(within(confirm).queryByText(NO_ACCOUNT)).toBeNull();

		answer.resolve(HttpResponse.json({ status: 400 }, { status: 400 }));
		await within(confirm).findByText(
			"We could not count the accounts that sign in only with this provider",
		);
		expect(within(confirm).queryByText(NO_ACCOUNT)).toBeNull();
		expect(action.getAttribute("aria-disabled")).not.toBe("true");
	});

	it("are not asked about when a provider is enabled again", async () => {
		const writes: ProviderWrite[] = [];
		serveProviderList(() => HttpResponse.json([{ ...github, enabled: false }, acmeGitLab]));
		const counted = serveDependentAccounts(() => HttpResponse.json({ count: 6 }));
		server.use(
			http.patch("*/admin/login-providers/github", async ({ request }) => {
				await recordWrite(writes, request);
				return HttpResponse.json(github);
			}),
		);

		renderLoginProvidersRoute();
		fireEvent.click(
			await screen.findByRole("switch", { name: "GitHub", checked: false }, ROUTE_RENDER_WAIT),
		);
		await waitFor(() =>
			expect(writes).toStrictEqual([
				{ method: "PATCH", path: "/admin/login-providers/github", body: { enabled: true } },
			]),
		);
		expect(screen.queryByRole("alertdialog")).toBeNull();
		expect(counted).toStrictEqual([]);
	});
});

describe("deleting a sign-in provider", () => {
	it("shows the provider as deleted on 503 journal-pending", async () => {
		let providers = [provider("github", "GitHub"), provider("gitlab", "ACME GitLab")];
		server.use(
			http.get("*/admin/login-providers", () => HttpResponse.json(providers)),
			http.delete("*/admin/login-providers/gitlab", () => {
				providers = [provider("github", "GitHub")];
				return HttpResponse.json(
					{ status: 503, type: problemType("journal-pending") },
					{ status: 503 },
				);
			}),
		);
		renderLoginProvidersRoute();

		fireEvent.click(
			await screen.findByRole("button", { name: "Delete ACME GitLab" }, ROUTE_RENDER_WAIT),
		);
		const confirm = await screen.findByRole("alertdialog", {
			name: "Delete provider “ACME GitLab”?",
		});
		await within(confirm).findByText(NO_ACCOUNT);
		fireEvent.click(within(confirm).getByRole("button", { name: "Delete provider" }));

		await screen.findByText("Sign-in provider deleted. The recovery copy is pending.");
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		expect(screen.queryByRole("button", { name: "Delete ACME GitLab" })).toBeNull();
	});
});

describe("instance sign-in provider dialogs", () => {
	it("keeps another provider's open edit when a row toggle settles, and closes it on its own save", async () => {
		let githubRow: Wire<LoginProviderView> = github;
		let acmeRow: Wire<LoginProviderView> = acmeGitLab;
		let toggle = deferred();
		const writes: ProviderWrite[] = [];
		serveProviderList(() => HttpResponse.json([githubRow, acmeRow]));
		server.use(
			http.patch("*/admin/login-providers/github", async ({ request }) => {
				await recordWrite(writes, request);
				await toggle.promise;
				githubRow = { ...githubRow, enabled: githubRow.enabled !== true };
				return HttpResponse.json(githubRow);
			}),
			http.patch("*/admin/login-providers/gitlab-acme", async ({ request }) => {
				await recordWrite(writes, request);
				acmeRow = { ...acmeRow, displayName: "ACME GitLab EU" };
				return HttpResponse.json(acmeRow);
			}),
		);

		renderLoginProvidersRoute();
		await disable("GitHub");
		await waitFor(() => expect(writes).toHaveLength(1));
		fireEvent.click(screen.getByRole("button", { name: "Edit ACME GitLab" }));
		const form = await screen.findByRole("dialog", { name: "Edit sign-in provider" });
		fireEvent.change(within(form).getByLabelText("Display name"), {
			target: { value: "ACME GitLab EU" },
		});

		toggle.resolve();
		await screen.findByRole("switch", { name: "GitHub", checked: false, hidden: true });
		expect(
			isOpen("Edit sign-in provider"),
			"The settled toggle leaves the other provider's form open",
		).toBe(true);
		expect(within(form).getByLabelText<HTMLInputElement>("Display name").value).toBe(
			"ACME GitLab EU",
		);
		expect(writes).toStrictEqual([
			{ method: "PATCH", path: "/admin/login-providers/github", body: { enabled: false } },
		]);

		fireEvent.click(within(form).getByRole("button", { name: "Save changes" }));
		await waitFor(() =>
			expect(screen.queryByRole("dialog", { name: "Edit sign-in provider" })).toBeNull(),
		);
		await screen.findByRole("button", { name: "Edit ACME GitLab EU" });
		expect(writes.at(-1)).toStrictEqual({
			method: "PATCH",
			path: "/admin/login-providers/gitlab-acme",
			body: {
				displayName: "ACME GitLab EU",
				scopes: "read_user",
			},
		});

		// A toggle in flight on one row does not hold another provider's form.
		toggle = deferred();
		fireEvent.click(screen.getByRole("switch", { name: "GitHub", checked: false }));
		await waitFor(() => expect(writes).toHaveLength(3));
		fireEvent.click(screen.getByRole("button", { name: "Edit ACME GitLab EU" }));
		const next = await screen.findByRole("dialog", { name: "Edit sign-in provider" });
		expect(
			within(next).getByRole<HTMLButtonElement>("button", { name: "Save changes" }).disabled,
		).toBe(false);
		await dismissForm(next, "Edit sign-in provider");
		toggle.resolve();
		await screen.findByRole("switch", { name: "GitHub", checked: true });
		expect(writes.map(({ path }) => path)).toStrictEqual([
			"/admin/login-providers/github",
			"/admin/login-providers/gitlab-acme",
			"/admin/login-providers/github",
		]);
	});

	it("settles a save against the form that sent it, never a form opened since", async () => {
		let listed: Wire<LoginProviderView>[] = [github];
		const answers = [
			deferred<Response>(),
			deferred<Response>(),
			deferred<Response>(),
			deferred<Response>(),
		] as const;
		const writes: ProviderWrite[] = [];
		serveProviderList(() => HttpResponse.json(listed));
		// Each create is answered, in order, by its own held response.
		server.use(
			...answers.map((answer) =>
				http.post(
					"*/admin/login-providers",
					async ({ request }) => {
						await recordWrite(writes, request);
						return answer.promise;
					},
					{ once: true },
				),
			),
		);

		renderLoginProvidersRoute();
		await screen.findByRole("switch", { name: "GitHub", checked: true }, ROUTE_RENDER_WAIT);

		// The first form is sent, then dismissed while its save is out (ADR 0027).
		const first = await openCreateForm();
		fillCreateForm(first, "gitlab-acme");
		fireEvent.click(within(first).getByRole("button", { name: "Add provider" }));
		await waitFor(() => expect(writes).toHaveLength(1));
		await dismissForm(first, "Add sign-in provider");

		// The form opened next saves on its own while the dismissed save is still out, and closes.
		const second = await openCreateForm();
		fillCreateForm(second, "outline-acme");
		const save = within(second).getByRole<HTMLButtonElement>("button", { name: "Add provider" });
		expect(save.disabled, "A dismissed save does not hold the form opened since").toBe(false);
		fireEvent.click(save);
		await waitFor(() => expect(writes).toHaveLength(2));
		await waitFor(() => expect(save.disabled, "A form's own save holds it").toBe(true));
		const outlineRow = {
			...acmeGitLab,
			registrationId: "outline-acme",
			displayName: "ACME Outline",
		};
		listed = [github, outlineRow];
		answers[1].resolve(HttpResponse.json(outlineRow, { status: 201 }));
		await waitFor(() =>
			expect(screen.queryByRole("dialog", { name: "Add sign-in provider" })).toBeNull(),
		);
		await screen.findByRole("switch", { name: "ACME Outline", checked: true });

		// The dismissed save settling later leaves the draft opened since.
		const third = await openCreateForm();
		fireEvent.change(within(third).getByLabelText("Registration ID"), {
			target: { value: "gitlab-lab" },
		});
		listed = [github, acmeGitLab, outlineRow];
		answers[0].resolve(HttpResponse.json(acmeGitLab, { status: 201 }));
		await screen.findByRole("switch", { name: "ACME GitLab", checked: true, hidden: true });
		expect(isOpen("Add sign-in provider"), "The first save leaves the form opened since").toBe(
			true,
		);
		expect(within(third).getByLabelText<HTMLInputElement>("Registration ID").value).toBe(
			"gitlab-lab",
		);

		// A dismissed save that needs a fresh sign-in does not take the place of the form on screen.
		fillCreateForm(third, "gitlab-lab");
		fireEvent.click(within(third).getByRole("button", { name: "Add provider" }));
		await waitFor(() => expect(writes).toHaveLength(3));
		await dismissForm(third, "Add sign-in provider");
		const fourth = await openCreateForm();
		fireEvent.change(within(fourth).getByLabelText("Registration ID"), {
			target: { value: "gitlab-dev" },
		});
		answers[2].resolve(HttpResponse.json(STEP_UP_REQUIRED, { status: 403 }));
		await screen.findByText(STEP_UP_REQUIRED.detail);
		expect(screen.queryByRole("dialog", { name: "Confirm access" })).toBeNull();
		expect(isOpen("Add sign-in provider")).toBe(true);
		expect(within(fourth).getByLabelText<HTMLInputElement>("Registration ID").value).toBe(
			"gitlab-dev",
		);

		// The form's own refusal replaces it with the ask, and the refused save is not sent again.
		fillCreateForm(fourth, "gitlab-dev");
		fireEvent.click(within(fourth).getByRole("button", { name: "Add provider" }));
		await waitFor(() => expect(writes).toHaveLength(4));
		answers[3].resolve(HttpResponse.json(STEP_UP_REQUIRED, { status: 403 }));
		const ask = await screen.findByRole("dialog", { name: "Confirm access" });
		expect(screen.queryByRole("dialog", { name: "Add sign-in provider" })).toBeNull();
		fireEvent.click(within(ask).getByRole("button", { name: "Close" }));
		await waitFor(() =>
			expect(screen.queryByRole("dialog", { name: "Confirm access" })).toBeNull(),
		);
		expect(writes).toStrictEqual(
			["gitlab-acme", "outline-acme", "gitlab-lab", "gitlab-dev"].map((registrationId) => ({
				method: "POST",
				path: "/admin/login-providers",
				body: {
					registrationId,
					type: "GITLAB",
					baseUrl: `https://${registrationId}.example.test`,
					clientId: `${registrationId}-client`,
					clientSecret: `${registrationId}-secret`,
				},
			})),
		);
	});

	it("withdraws an open edit when the provider list is refused, and does not bring it back", async () => {
		let answer = answerBothProviders;
		const reads = serveProviderList(() => answer());
		const writes: ProviderWrite[] = [];
		server.use(
			http.all("*/admin/login-providers/:registrationId", async ({ request }) => {
				await recordWrite(writes, request);
				return HttpResponse.json(acmeGitLab);
			}),
		);

		const queryClient = renderRouteAt("/admin/login-providers");
		fireEvent.click(
			await screen.findByRole("button", { name: "Edit ACME GitLab" }, ROUTE_RENDER_WAIT),
		);
		const form = await screen.findByRole("dialog", { name: "Edit sign-in provider" });
		fireEvent.change(within(form).getByLabelText("Display name"), {
			target: { value: "ACME GitLab EU" },
		});

		answer = () => refusal(403);
		await rereadProviders(queryClient);
		await screen.findByText("You do not have access to sign-in providers");
		await waitFor(() =>
			expect(
				screen.queryByRole("dialog", { name: "Edit sign-in provider" }),
				"A refused list takes back the open edit",
			).toBeNull(),
		);

		answer = () => refusal(503);
		await rereadProviders(queryClient);
		await screen.findByText("We could not load sign-in providers");
		expect(screen.queryByText("ACME GitLab")).toBeNull();
		expect(screen.queryByRole("dialog")).toBeNull();

		answer = () => HttpResponse.json([github, acmeGitLab]);
		await rereadProviders(queryClient);
		await screen.findByRole("button", { name: "Edit ACME GitLab" });
		expect(screen.queryByRole("dialog")).toBeNull();

		// A provider the admin is still writing is their own draft, not data the refused read took back.
		const draft = await openCreateForm();
		fireEvent.change(within(draft).getByLabelText("Registration ID"), {
			target: { value: "outline-acme" },
		});
		answer = () => refusal(403);
		await rereadProviders(queryClient);
		await screen.findByText("You do not have access to sign-in providers");
		expect(isOpen("Add sign-in provider")).toBe(true);
		expect(within(draft).getByLabelText<HTMLInputElement>("Registration ID").value).toBe(
			"outline-acme",
		);

		expect(reads).toStrictEqual([200, 403, 503, 200, 403]);
		expect(writes).toStrictEqual([]);
	});

	it("drops a refused provider's delete confirm, and keeps an open one on the current row", async () => {
		let answer = () => HttpResponse.json([github, acmeGitLab]);
		const reads = serveProviderList(() => answer());
		const writes: ProviderWrite[] = [];
		server.use(
			http.all("*/admin/login-providers/:registrationId", async ({ request }) => {
				await recordWrite(writes, request);
				answer = () => HttpResponse.json([github]);
				return new HttpResponse(null, { status: 204 });
			}),
		);

		const queryClient = renderRouteAt("/admin/login-providers");
		fireEvent.click(
			await screen.findByRole("button", { name: "Delete ACME GitLab" }, ROUTE_RENDER_WAIT),
		);
		await screen.findByRole("alertdialog", { name: "Delete provider “ACME GitLab”?" });

		answer = () => refusal(403);
		await rereadProviders(queryClient);
		await screen.findByText("You do not have access to sign-in providers");
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());

		answer = () => refusal(503);
		await rereadProviders(queryClient);
		await screen.findByText("We could not load sign-in providers");
		expect(screen.queryByText("ACME GitLab")).toBeNull();

		const renamed = { ...acmeGitLab, displayName: "ACME GitLab EU" };
		answer = () => HttpResponse.json([github, renamed]);
		await rereadProviders(queryClient);
		await screen.findByRole("button", { name: "Delete ACME GitLab EU", hidden: true });
		expect(
			screen.queryByRole("alertdialog"),
			"A later read does not reopen the refused delete confirm",
		).toBeNull();

		fireEvent.click(screen.getByRole("button", { name: "Delete ACME GitLab EU" }));
		await screen.findByRole("alertdialog", { name: "Delete provider “ACME GitLab EU”?" });
		answer = () => HttpResponse.json([github, { ...acmeGitLab, displayName: "ACME GitLab West" }]);
		await rereadProviders(queryClient);
		const confirm = await screen.findByRole("alertdialog", {
			name: "Delete provider “ACME GitLab West”?",
		});
		fireEvent.click(within(confirm).getByRole("button", { name: "Delete provider" }));
		await waitFor(() => expect(screen.queryByRole("alertdialog")).toBeNull());
		await waitFor(() => expect(screen.queryByText("ACME GitLab West")).toBeNull());

		expect(reads.slice(0, 5)).toStrictEqual([200, 403, 503, 200, 200]);
		expect(writes).toStrictEqual([
			{ method: "DELETE", path: "/admin/login-providers/gitlab-acme" },
		]);
	});
});
