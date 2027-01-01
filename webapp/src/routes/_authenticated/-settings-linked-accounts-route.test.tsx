import {
	act,
	type BoundFunctions,
	cleanup,
	fireEvent,
	type queries,
	screen,
	waitFor,
	within,
} from "@testing-library/react";
import { HttpResponse, http } from "msw";
import { beforeAll, afterEach, assert, describe, expect, it, vi } from "vitest";
import { exampleWireReference } from "@/stories/integrations/test-data";

import { listLinkedIdentitiesQueryKey } from "@/api/@tanstack/react-query.gen";
import type { IdentityProviderView, IdentityView, LinkedProvider } from "@/api/types.gen";
import type { Wire } from "@/lib/dates";
import { toast } from "@/lib/toast";
import { currentUser } from "@/mocks/fixtures/auth";
import { server } from "@/mocks/server";
import { captureNavigation, restoreNavigation } from "@/test/navigation";
import { loadRouteCode, ROUTE_RENDER_WAIT, renderRouteAt } from "@/test/router-harness";

beforeAll(async () => loadRouteCode("/settings/account", "/login"), ROUTE_RENDER_WAIT.timeout);

afterEach(restoreNavigation);

/** A connected account as the server keeps it: the identity row and the origin it is linked to. */
interface Connected {
	identity: Wire<IdentityView>;
	origin: LinkedProvider;
}

function connected(
	id: number,
	displayName: string,
	origin: LinkedProvider,
	use: IdentityView["use"],
): Connected {
	return {
		identity: {
			id,
			serverId: origin.serverId,
			use,
			reference: exampleWireReference({
				kind: "identity",
				provider: origin.type ?? "",
				id: String(id),
				title: displayName,
				host: origin.serverUrl === undefined ? undefined : new URL(origin.serverUrl).host,
			}),
			canDisconnect: true,
			providerType: origin.type ?? "",
			subject: `subject-${id}`,
			displayName,
		},
		origin,
	};
}

const github = connected(
	1,
	"The Octocat",
	{
		serverId: 11,
		type: "GITHUB",
		serverUrl: "https://api.github.com",
	},
	"SIGN_IN",
);
const publicGitLab = connected(
	2,
	"Tux on GitLab.com",
	{
		serverId: 12,
		type: "GITLAB",
		serverUrl: "https://gitlab.com",
	},
	"SIGN_IN",
);
const lrzGitLab = connected(
	3,
	"Tux at LRZ",
	{
		serverId: 13,
		type: "GITLAB",
		serverUrl: "https://gitlab.lrz.de",
	},
	"SIGN_IN",
);
const acmeOutline = connected(
	4,
	"Octo at ACME",
	{
		serverId: 14,
		type: "OUTLINE",
		serverUrl: "https://outline.acme.test",
	},
	"LINK_ONLY",
);
const researchOutline = connected(
	5,
	"Octo in Research",
	{
		serverId: 15,
		type: "OUTLINE",
		serverUrl: "https://docs.research.test",
	},
	"LINK_ONLY",
);

/** What the instance offers to connect, with the canonical origin discovery reports. */
const providers: IdentityProviderView[] = [
	{
		registrationId: "github",
		displayName: "GitHub",
		serverId: 11,
		providerType: "GITHUB",
		use: "SIGN_IN",
		baseUrl: "https://github.com",
	},
	{
		registrationId: "gitlab",
		displayName: "GitLab",
		serverId: 12,
		providerType: "GITLAB",
		use: "SIGN_IN",
		baseUrl: "https://gitlab.com",
	},
	{
		registrationId: "gitlab-lrz",
		displayName: "LRZ GitLab",
		serverId: 13,
		providerType: "GITLAB",
		use: "SIGN_IN",
		baseUrl: "https://gitlab.lrz.de",
	},
	{
		registrationId: "outline-acme",
		displayName: "ACME Outline",
		serverId: 14,
		providerType: "OUTLINE",
		use: "LINK_ONLY",
		baseUrl: "https://outline.acme.test",
	},
	{
		registrationId: "outline-research",
		displayName: "Research Outline",
		serverId: 15,
		providerType: "OUTLINE",
		use: "LINK_ONLY",
		baseUrl: "https://docs.research.test",
	},
	{
		registrationId: "dev",
		displayName: "Developer sign-in",
		providerType: "DEV",
		use: "DEV_SIGN_IN",
	},
];

/** The same account when the server answers that it must stay connected. */
const kept = ({ identity, origin }: Connected): Connected => ({
	identity: { ...identity, canDisconnect: false },
	origin,
});

/**
 * The account behind `/user` and `/user/identities`, which every read takes fresh from here. A
 * disconnect removes the identity and the origin it was linked to, or leaves the accounts in `left`.
 */
function serveAccount(initial: Connected[], left?: Connected[]) {
	const account = { connected: [...initial], disconnected: [] as number[] };
	server.use(
		http.get("*/user", () =>
			HttpResponse.json({
				...currentUser,
				linkedProviders: account.connected.map(({ origin }) => origin),
			}),
		),
		http.get("*/user/identities", () =>
			HttpResponse.json(account.connected.map(({ identity }) => identity)),
		),
		http.get("*/identity-providers", () => HttpResponse.json(providers)),
		http.delete("*/user/identities/:id", ({ params }) => {
			const id = Number(params.id);
			account.disconnected.push(id);
			account.connected = left ?? account.connected.filter(({ identity }) => identity.id !== id);
			return new HttpResponse(null, { status: 204 });
		}),
	);
	return account;
}

async function connectedAccounts() {
	const region = await screen.findByRole(
		"region",
		{ name: "Connected accounts" },
		ROUTE_RENDER_WAIT,
	);
	await within(region).findAllByRole("button", { name: /^Disconnect /u });
	return within(region);
}

function connectAction(region: BoundFunctions<typeof queries>, label: string) {
	return region.queryAllByRole("button", { name: `Connect ${label}` });
}

describe("connected accounts on the settings page", () => {
	it("confirms the Figma handle once and keeps it out of the account list and cache", async () => {
		const success = vi.spyOn(toast, "success");
		try {
			serveAccount([
				github,
				{
					origin: { serverId: 16, type: "FIGMA" },
					identity: {
						id: 6,
						serverId: 16,
						providerType: "FIGMA",
						use: "SIGN_IN",
						reference: exampleWireReference({ provider: "FIGMA", kind: "person", id: "figma-42" }),
						canDisconnect: true,
						subject: "figma-42",
						linkConfirmation: "Example designer",
					},
				},
			]);
			const cache = renderRouteAt("/settings/account");
			const accounts = await connectedAccounts();
			accounts.getByText("Figma");
			expect(success).toHaveBeenCalledWith("Connected Example designer");
			expect(accounts.queryByText("Example designer")).toBeNull();
			expect(JSON.stringify(cache.getQueryData(listLinkedIdentitiesQueryKey({})))).not.toContain(
				"Example designer",
			);
		} finally {
			success.mockRestore();
		}
	});

	it.each(["/settings/account", "/settings/account?chromeWorkspace=beta#connected-accounts"])(
		"keeps the current settings destination when connecting an account from %s",
		async (returnTo) => {
			serveAccount([github, publicGitLab]);
			renderRouteAt(returnTo);
			const region = await connectedAccounts();
			const assigned = captureNavigation();

			fireEvent.click(region.getByRole("button", { name: "Connect LRZ GitLab" }));

			await waitFor(() => expect(assigned).toHaveLength(1));
			const [target] = assigned;
			assert(target !== undefined);
			const authorization = new URL(target);
			expect(authorization.origin + authorization.pathname).toBe(
				"http://localhost:3000/api/auth/login",
			);
			expect(authorization.searchParams.get("provider")).toBe("gitlab-lrz");
			expect(authorization.searchParams.get("mode")).toBe("link");
			expect(authorization.searchParams.get("returnTo")).toBe(returnTo);
		},
	);

	it("offers another GitLab instance while GitLab.com is connected, until that instance is connected too", async () => {
		const account = serveAccount([github, publicGitLab]);
		renderRouteAt("/settings/account");
		const region = await connectedAccounts();

		expect(connectAction(region, "LRZ GitLab")).toHaveLength(1);
		expect(connectAction(region, "GitLab")).toHaveLength(0);
		expect(connectAction(region, "GitHub")).toHaveLength(0);
		expect(connectAction(region, "Developer sign-in")).toHaveLength(0);

		// Connecting goes through the provider's sign-in and back, so the page reads the account anew.
		account.connected.push(lrzGitLab);
		cleanup();
		renderRouteAt("/settings/account");
		const after = await connectedAccounts();
		await after.findByText("Tux at LRZ");
		expect(connectAction(after, "LRZ GitLab")).toHaveLength(0);
		expect(connectAction(after, "GitLab")).toHaveLength(0);
	});

	it("keeps a second Outline offered while the first is connected, and offers the first again once it is disconnected", async () => {
		const account = serveAccount([github, publicGitLab, acmeOutline]);
		renderRouteAt("/settings/account");
		const region = await connectedAccounts();

		expect(connectAction(region, "Research Outline")).toHaveLength(1);
		expect(connectAction(region, "ACME Outline")).toHaveLength(0);

		account.connected.push(researchOutline);
		cleanup();
		renderRouteAt("/settings/account");
		const both = await connectedAccounts();
		await both.findByText("Octo in Research");
		expect(connectAction(both, "Research Outline")).toHaveLength(0);
		expect(connectAction(both, "ACME Outline")).toHaveLength(0);

		fireEvent.click(both.getByRole("button", { name: "Disconnect Octo at ACME" }));
		const confirm = await screen.findByRole("button", { name: "Disconnect" });
		act(() => confirm.focus());
		fireEvent.click(confirm);

		await waitFor(() => expect(connectAction(both, "ACME Outline")).toHaveLength(1));
		await waitFor(() =>
			expect(document.activeElement).toBe(
				both.getByRole("heading", { name: "Connected accounts" }),
			),
		);
		expect(account.disconnected).toStrictEqual([4]);
		expect(both.queryByText("Octo at ACME")).toBeNull();
		expect(connectAction(both, "Research Outline")).toHaveLength(0);
	});

	it("keeps the only sign-in account beside a link-only one, and lets the link-only one go", async () => {
		const account = serveAccount([kept(github), acmeOutline]);
		renderRouteAt("/settings/account");
		const region = await connectedAccounts();

		// GitLab is offered to connect, which would let GitHub go; Outline would not.
		region.getByText("To disconnect this account, connect another one you can sign in with first.");
		expect(region.queryByRole("button", { name: "Disconnect The Octocat" })).toBeNull();

		fireEvent.click(region.getByRole("button", { name: "Disconnect Octo at ACME" }));
		fireEvent.click(await screen.findByRole("button", { name: "Disconnect" }));
		await waitFor(() => expect(account.disconnected).toStrictEqual([4]));
		await waitFor(() => expect(region.queryByText("Octo at ACME")).toBeNull());
		expect(region.queryByRole("button", { name: "Disconnect The Octocat" })).toBeNull();
	});

	it("does not offer an unclassified registration or claim it is connected", async () => {
		serveAccount([kept(github), acmeOutline]);
		server.use(
			http.get("*/identity-providers", () =>
				HttpResponse.json([
					{ registrationId: "gitlab", providerType: "GITLAB", displayName: "GitLab" },
				]),
			),
		);
		renderRouteAt("/settings");
		const region = await connectedAccounts();
		expect(connectAction(region, "GitLab")).toHaveLength(0);
		expect(region.queryByText(/connected all available providers/u)).toBeNull();
	});

	it("lets either of two sign-in accounts go, and keeps the one left", async () => {
		const account = serveAccount([github, publicGitLab, acmeOutline], [kept(github), acmeOutline]);
		renderRouteAt("/settings/account");
		const region = await connectedAccounts();
		expect(region.queryByText(/connect another one you can sign in with/u)).toBeNull();

		fireEvent.click(region.getByRole("button", { name: "Disconnect Tux on GitLab.com" }));
		fireEvent.click(await screen.findByRole("button", { name: "Disconnect" }));
		await waitFor(() => expect(account.disconnected).toStrictEqual([2]));
		await region.findByText(/connect another one you can sign in with/u);
		expect(region.queryByRole("button", { name: "Disconnect The Octocat" })).toBeNull();
		region.getByRole("button", { name: "Disconnect Octo at ACME" });
	});

	it("keeps an account that the server keeps, although another sign-in account is connected", async () => {
		serveAccount([kept(github), publicGitLab]);
		renderRouteAt("/settings/account");
		const region = await connectedAccounts();

		region.getByRole("button", { name: "Disconnect Tux on GitLab.com" });
		region.getByText("To disconnect this account, connect another one you can sign in with first.");
		expect(region.queryByRole("button", { name: "Disconnect The Octocat" })).toBeNull();
	});

	it("matches a server by ID even if the linked account has no address", async () => {
		serveAccount([
			connected(1, "The Octocat", { serverId: 11, type: "GITHUB" }, "SIGN_IN"),
			connected(2, "Tux at LRZ", { serverId: 13, type: "GITLAB" }, "SIGN_IN"),
			connected(3, "Octo at ACME", { serverId: 14, type: "OUTLINE" }, "LINK_ONLY"),
		]);
		renderRouteAt("/settings/account");
		const region = await connectedAccounts();

		expect(connectAction(region, "GitLab")).toHaveLength(1);
		expect(connectAction(region, "LRZ GitLab")).toHaveLength(0);
		expect(connectAction(region, "GitHub")).toHaveLength(0);
		expect(connectAction(region, "ACME Outline")).toHaveLength(0);
		expect(connectAction(region, "Research Outline")).toHaveLength(1);
	});

	it("offers sign-in even when a workspace link uses the same server or address", async () => {
		serveAccount([
			kept(github),
			connected(2, "Tux at work", publicGitLab.origin, "LINK_ONLY"),
			connected(3, "Octo at work", { ...acmeOutline.origin, serverId: 77 }, "LINK_ONLY"),
		]);
		renderRouteAt("/settings/account");
		const region = await connectedAccounts();
		expect(connectAction(region, "GitLab")).toHaveLength(1);
		expect(connectAction(region, "ACME Outline")).toHaveLength(1);
	});
});
