import { expect, fn, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReference } from "@/stories/integrations/test-data";

import type { IdentityProviderView, IdentityView } from "@/api/types.gen";
import { expectNoPageOverflow } from "@/stories/reflow";

import { LinkedAccountsSection } from "./LinkedAccountsSection";

const github: IdentityView = {
	id: 1,
	reference: exampleReference({
		kind: "account",
		id: "1",
		provider: "GITHUB",
		title: "The Octocat",
		nativeLabel: "octocat",
	}),
	providerType: "GITHUB",
	use: "SIGN_IN",
	canDisconnect: true,
	subject: "12345",
	username: "octocat",
	displayName: "The Octocat",
	lastLoginAt: new Date("2026-05-20T10:00:00Z"),
};

/** GitHub while no other connected account can sign the person in. */
const onlyGithub: IdentityView = { ...github, canDisconnect: false };

const gitlab: IdentityView = {
	id: 2,
	reference: exampleReference({
		kind: "account",
		id: "2",
		provider: "GITLAB",
		title: "Tux",
		nativeLabel: "tux",
		host: "gitlab.com",
	}),
	providerType: "GITLAB",
	use: "SIGN_IN",
	canDisconnect: true,
	subject: "67890",
	username: "tux",
	displayName: "Tux",
	lastLoginAt: new Date("2026-04-02T09:30:00Z"),
};

const outline: IdentityView = {
	id: 3,
	reference: exampleReference({
		kind: "account",
		id: "3",
		provider: "OUTLINE",
		title: "Octo Docs",
		nativeLabel: "octocat",
		host: "outline.acme.test",
	}),
	providerType: "OUTLINE",
	use: "LINK_ONLY",
	canDisconnect: true,
	subject: "o-1",
	username: "octocat",
	displayName: "Octo Docs",
};

const slack: IdentityView = {
	id: 4,
	reference: exampleReference({
		kind: "account",
		id: "4",
		provider: "SLACK",
		title: "Octo in Slack",
	}),
	providerType: "SLACK",
	use: "LINK_ONLY",
	canDisconnect: true,
	subject: "U-1",
	displayName: "Octo in Slack",
};

const githubProvider: IdentityProviderView = {
	registrationId: "github",
	baseUrl: "https://github.com",
	displayName: "GitHub",
	providerType: "GITHUB",
	use: "SIGN_IN",
};
const gitlabProvider: IdentityProviderView = {
	registrationId: "gitlab",
	displayName: "GitLab",
	providerType: "GITLAB",
	use: "SIGN_IN",
	baseUrl: "https://gitlab.com",
};
const lrzGitlabProvider: IdentityProviderView = {
	registrationId: "gitlab-lrz",
	displayName: "LRZ GitLab",
	providerType: "GITLAB",
	use: "SIGN_IN",
	baseUrl: "https://gitlab.lrz.de",
};

const githubLinked = { type: "GITHUB", serverUrl: "https://github.com" };
const gitlabLinked = { type: "GITLAB", serverUrl: "https://gitlab.com" };
const outlineLinked = { type: "OUTLINE", serverUrl: "https://outline.acme.test" };
// An instance can run SEVERAL Outline deployments (unique on type + base URL), so Outline is a LIST
// of providers, never a single `find(...)` match — each unconnected one gets its own CTA.
const outlineProvider: IdentityProviderView = {
	registrationId: "outline-acme",
	displayName: "ACME Outline",
	providerType: "OUTLINE",
	use: "LINK_ONLY",
	baseUrl: "https://outline.acme.test",
};
const secondOutlineProvider: IdentityProviderView = {
	registrationId: "outline-research",
	displayName: "Research Outline",
	providerType: "OUTLINE",
	use: "LINK_ONLY",
	baseUrl: "https://docs.research.test",
};

/**
 * Connected accounts can identify your work, let you sign in, or do both.
 * Keep at least one sign-in method connected. Slack and Outline cannot replace it.
 */
const meta = preview.meta({
	component: LinkedAccountsSection,
	parameters: { layout: "centered" },
	argTypes: {
		onLink: { description: "Start sign-in with the selected provider to connect an account." },
		onUnlink: { description: "Disconnect the account with this identity ID." },
		unlinkingId: {
			control: "number",
			description: "The matching row shows progress and blocks repeat clicks.",
		},
	},
	args: {
		state: { status: "ready" },
		onLink: fn(),
		onUnlink: fn(),
		identities: [github, gitlab],
		providers: [githubProvider, gitlabProvider],
		linkedProviders: [githubLinked, gitlabLinked],
	},
});

/** When two accounts support sign-in, you can disconnect either one after confirmation. */
export const Default = meta.story({
	play: async ({ args, canvas }) => {
		const triggers = await canvas.findAllByRole("button", { name: /^disconnect /iu });
		await expect(triggers).toHaveLength(2);
		const [firstTrigger] = triggers;
		if (!firstTrigger) {
			throw new Error("No linked account rendered a disconnect control");
		}
		await expect(firstTrigger).toBeEnabled();
		// A linked account is a grant to sign in or to attribute work, so page tools never see its
		// Disconnect (ADR 0170 decision 4).
		await expect(firstTrigger).toHaveAttribute("data-agent-hidden");

		// Drive the confirm flow: open the dialog, then confirm. The dialog renders in a portal,
		// so query the whole document for its destructive "Disconnect" action.
		await userEvent.click(firstTrigger);
		const action = await screen.findByRole("button", { name: "Disconnect" });
		await userEvent.click(action);
		await expect(args.onUnlink).toHaveBeenCalledWith(1);
	},
});

/** Connected accounts show the provider name next to the account name. */
export const MultipleIdentities = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		identities: [github, gitlab, outline],
		providers: [githubProvider, gitlabProvider, outlineProvider],
		linkedProviders: [githubLinked, gitlabLinked, outlineLinked],
	},
	play: async ({ canvas }) => {
		canvas.getByText("Outline");
		// Two sign-in accounts: each of the three, the link-only one too, can be disconnected.
		const actions = canvas.getAllByRole("button", { name: /^Disconnect /u });
		await expect(actions).toHaveLength(3);
		await expect(window.innerWidth).toBe(320);
		await expectNoPageOverflow();
		for (const action of actions) {
			const row = action.closest('[role="listitem"]');
			if (!row) {
				throw new Error("Missing connected account");
			}
			const padding = Number.parseFloat(getComputedStyle(row).paddingInlineEnd);
			const edge = row.getBoundingClientRect().right - padding;
			// A fractional grid track can round to the next Chromium layout unit.
			await expect(Math.abs(action.getBoundingClientRect().right - edge)).toBeLessThanOrEqual(
				1 / 64,
			);
		}
		await expect(canvas.queryByText(/stays connected|connect another one/u)).toBeNull();
		await expect(canvas.queryByText("OUTLINE")).not.toBeInTheDocument();
		await expect(canvas.queryByText("GITHUB")).not.toBeInTheDocument();
		// Outline is already linked → no Outline connect CTA is offered.
		await expect(canvas.queryByRole("button", { name: /^Connect ACME Outline$/u })).toBeNull();
	},
});

/** The last sign-in method shows why you cannot disconnect it. */
export const SingleIdentity = meta.story({
	args: { identities: [onlyGithub], providers: [githubProvider], linkedProviders: [githubLinked] },
	play: async ({ args, canvas }) => {
		// The lockout reason is always-visible text (not a disabled button), so SR/keyboard users
		// can read why disconnect is unavailable. No other sign-in account is offered to connect.
		canvas.getByText(
			"This account stays connected because you have no other account to sign in with.",
		);
		await expect(canvas.queryByRole("button", { name: /^disconnect /iu })).toBeNull();
		await expect(args.onUnlink).not.toHaveBeenCalled();
	},
});

/** You can disconnect Slack and Outline independently. Neither lets you sign in, so GitHub must stay connected. */
export const OnlySignInBesideLinkOnly = meta.story({
	args: {
		identities: [onlyGithub, slack, outline],
		providers: [githubProvider],
		linkedProviders: [githubLinked, outlineLinked],
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText(/no other account to sign in with/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /^Disconnect The Octocat/u })).toBeNull();
		await expect(canvas.getByRole("button", { name: /^Disconnect Octo Docs/u })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Disconnect Octo in Slack" }));
		await userEvent.click(await screen.findByRole("button", { name: "Disconnect" }));
		await expect(args.onUnlink).toHaveBeenCalledWith(4);
	},
});

/** GitLab no longer accepts sign-in, so it can go. GitHub stays, because GitLab cannot replace it. */
export const BesideATurnedOffProvider = meta.story({
	args: { identities: [onlyGithub, gitlab], providers: [githubProvider] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/no other account to sign in with/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /^Disconnect The Octocat/u })).toBeNull();
		await expect(canvas.getByRole("button", { name: "Disconnect Tux tux" })).toBeVisible();
	},
});

export const UnknownIdentity = meta.story({
	args: {
		identities: [
			onlyGithub,
			{
				id: 8,
				providerType: "RETIRED",
				reference: { availability: "UNAVAILABLE" },
				canDisconnect: true,
				subject: "8",
				displayName: "Old account",
			},
		],
		providers: [githubProvider],
		linkedProviders: [githubLinked],
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: /^Disconnect The Octocat/u })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Disconnect unavailable account" }));
		const dialog = await screen.findByRole("alertdialog", {
			name: "Disconnect unavailable account?",
		});
		await expect(canvas.queryByText("Old account")).toBeNull();
		await expect(dialog).not.toHaveTextContent(/sign in|attributing/iu);
	},
});

/** Connect GitLab before you disconnect GitHub, your only sign-in method. */
export const WithLinkableProvider = meta.story({
	args: { identities: [onlyGithub], linkedProviders: [githubLinked] },
	play: async ({ canvas }) => {
		canvas.getByRole("button", { name: /connect gitlab/iu });
		await expect(
			canvas.getByText(
				"To disconnect this account, connect another one you can sign in with first.",
			),
		).toBeVisible();
	},
});

/** An unconfigured GitLab provider cannot replace the last sign-in method. */
export const UnavailableSignInProvider = meta.story({
	args: {
		identities: [onlyGithub],
		linkedProviders: [githubLinked],
		providers: [githubProvider, { ...gitlabProvider, registrationId: "" }],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /connect gitlab/iu })).toBeDisabled();
		await expect(
			canvas.getByText(
				"This account stays connected because you have no other account to sign in with.",
			),
		).toBeVisible();
	},
});

/** Connect Figma as another way to sign in. */
export const ConnectFigma = meta.story({
	args: {
		identities: [onlyGithub],
		providers: [
			{ registrationId: "figma", providerType: "FIGMA", use: "SIGN_IN", displayName: "Figma" },
		],
	},
	play: async ({ args, canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Connect Figma" }));
		await expect(args.onLink).toHaveBeenCalledWith("figma");
	},
});

/** Figma is the only sign-in method. */
export const OnlyFigma = meta.story({
	args: {
		identities: [
			{
				id: 5,
				providerType: "FIGMA",
				reference: exampleReference({
					kind: "account",
					id: "5",
					provider: "FIGMA",
					title: "Figma",
				}),
				use: "SIGN_IN",
				canDisconnect: false,
				subject: "private-subject",
			},
		],
		providers: [],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/no other account to sign in with/u)).toBeVisible();
		await expect(
			canvas.queryByRole("button", { name: "Disconnect Figma" }),
		).not.toBeInTheDocument();
	},
});

/** If Figma supplies no display name, the row shows “Figma” and keeps the private identifier hidden. */
export const ConnectedFigma = meta.story({
	args: {
		identities: [
			github,
			{
				id: 5,
				reference: exampleReference({
					kind: "account",
					id: "5",
					provider: "FIGMA",
					title: "Figma",
				}),
				providerType: "FIGMA",
				use: "SIGN_IN",
				canDisconnect: true,
				subject: "private-subject",
				linkedAt: new Date("2026-10-24T11:00:00Z"),
			},
		],
		providers: [],
	},
	play: async ({ canvas }) => {
		canvas.getByRole("button", { name: "Disconnect Figma" });
		await expect(canvas.getAllByText("Figma").length).toBeGreaterThan(0);
		canvas.getByText(/^Connected (?!accounts)/u);
		await expect(canvas.queryByText("private-subject")).not.toBeInTheDocument();
	},
});

/** Choose between two Outline sites by name. Each button connects the corresponding site. */
export const OutlineConnectCTA = meta.story({
	args: {
		identities: [github, gitlab],
		providers: [githubProvider, gitlabProvider, outlineProvider, secondOutlineProvider],
	},
	play: async ({ args, canvas }) => {
		// Every unconnected Outline instance gets its own CTA, named by its display name.
		canvas.getByText("ACME Outline");
		canvas.getByText("Research Outline");

		await userEvent.click(canvas.getByRole("button", { name: "Connect Research Outline" }));
		await expect(args.onLink).toHaveBeenCalledWith("outline-research");
	},
});

export const WorkspaceGitHub = meta.story({
	args: {
		identities: [{ ...github, use: "LINK_ONLY" }],
		linkedProviders: [],
		providers: [githubProvider],
	},
	play: async ({ canvas, args }) => {
		await expect(canvas.getByText(/You can’t use it to sign in/u)).toBeVisible();
		await expect(canvas.queryByText(/Last sign-in/u)).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Connect GitHub" }));
		await expect(args.onLink).toHaveBeenCalledWith("github");
	},
});

export const GitHubEnterprise = meta.story({
	args: {
		providers: [
			githubProvider,
			{
				...githubProvider,
				registrationId: "engineering",
				baseUrl: "https://github.engineering.test",
				displayName: "Engineering GitHub",
			},
		],
	},
	play: async ({ canvas, args }) => {
		await expect(canvas.queryByRole("button", { name: "Connect GitHub" })).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Connect Engineering GitHub" }));
		await expect(args.onLink).toHaveBeenCalledWith("engineering");
	},
});
/** Connecting GitLab.com leaves the LRZ GitLab instance available. */
export const AnotherGitLabInstance = meta.story({
	args: { providers: [githubProvider, gitlabProvider, lrzGitlabProvider] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Connect LRZ GitLab" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Connect GitLab" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Connect GitHub" })).toBeNull();
	},
});

/** Only the second Outline site still needs a Connect button. */
export const OneOutlineOfTwoConnected = meta.story({
	args: {
		identities: [github, gitlab, outline],
		providers: [githubProvider, gitlabProvider, outlineProvider, secondOutlineProvider],
		linkedProviders: [githubLinked, gitlabLinked, outlineLinked],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Research Outline")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Connect ACME Outline" })).toBeNull();
	},
});

const schoolLogin: IdentityView = {
	id: 5,
	reference: exampleReference({
		kind: "account",
		id: "5",
		provider: "OIDC",
		title: "School Login",
		host: "login.school.test",
	}),
	providerType: "OIDC",
	use: "SIGN_IN",
	canDisconnect: true,
	subject: "3f6c2a1e-9b1d-4f0e-a2c4-5d6e7f8a9b0c",
	// The server names an OIDC identity by its login provider: no mirror names it, and its subject is an opaque key.
	displayName: "School Login",
};
// Two realms on one host are two issuers, so the server sends each issuer with its path.
const schoolLoginProvider: IdentityProviderView = {
	registrationId: "school",
	displayName: "School Login",
	providerType: "OIDC",
	use: "SIGN_IN",
	baseUrl: "https://login.school.test/realms/students",
};
const staffLoginProvider: IdentityProviderView = {
	registrationId: "school-staff",
	displayName: "Staff Login",
	providerType: "OIDC",
	use: "SIGN_IN",
	baseUrl: "https://login.school.test/realms/staff",
};
const schoolLoginLinked = { type: "OIDC", serverUrl: "https://login.school.test/realms/students" };

/** Single sign-on lets you disconnect GitHub. Another realm on the same host remains available. */
export const SingleSignOnBesideGitHub = meta.story({
	args: {
		identities: [github, schoolLogin],
		providers: [githubProvider, schoolLoginProvider, staffLoginProvider],
		linkedProviders: [githubLinked, schoolLoginLinked],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /^Disconnect The Octocat/u })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Disconnect School Login" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Connect Staff Login" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Connect School Login" })).toBeNull();
	},
});

/** When the provider is gone, the row shows the provider type and keeps the private identifier hidden. */
export const SingleSignOnWithoutItsProvider = meta.story({
	args: {
		identities: [
			github,
			{
				id: 5,
				providerType: "OIDC",
				reference: exampleReference({
					kind: "account",
					id: "5",
					provider: "OIDC",
					title: "Single sign-on",
				}),
				use: "SIGN_IN",
				canDisconnect: true,
				subject: schoolLogin.subject,
			},
		],
		providers: [githubProvider],
		linkedProviders: [githubLinked, schoolLoginLinked],
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(schoolLogin.subject)).toBeNull();
		await expect(canvas.getByRole("button", { name: "Disconnect Single sign-on" })).toBeVisible();
	},
});

/** Single sign-on is the only sign-in method. */
export const OnlySingleSignOn = meta.story({
	args: {
		identities: [{ ...schoolLogin, canDisconnect: false }],
		providers: [schoolLoginProvider],
		linkedProviders: [schoolLoginLinked],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/connect another one|no other account/u)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Disconnect School Login" })).toBeNull();
	},
});

/** Only the account being disconnected shows progress. */
export const Disconnecting = meta.story({
	args: { unlinkingId: 1 },
});

/** With no connected accounts, the page still lists available providers. */
export const Empty = meta.story({
	args: { identities: [], linkedProviders: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Connect GitHub" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /^Disconnect/u })).toBeNull();
	},
});

/** Placeholders reserve space until the accounts load. */
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Loading connected accounts…" })).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** If accounts fail to load, retry from the alert. */
export const ErrorState = meta.story({
	args: {
		state: {
			status: "error",
			error: { detail: "The identity service is unavailable." },
			pending: false,
			onRetry: fn(),
		},
		identities: [],
		providers: [],
		linkedProviders: [],
	},
	play: async ({ args, canvas }) => {
		canvas.getByText(/we could not load your connected accounts/iu);
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await expect(args.state.status === "error" && args.state.onRetry).toHaveBeenCalled();
	},
});

/** A matching login on a second server still identifies a different account. */
export const SameLoginOnTwoServers = meta.story({
	args: {
		identities: [
			gitlab,
			{
				...gitlab,
				id: 7,
				reference: exampleReference({
					kind: "account",
					id: "7",
					provider: "GITLAB",
					host: "git.example.org",
					title: "Tux",
					nativeLabel: "tux",
				}),
			},
		],
		providers: [],
	},
	play: async ({ canvas, args, userEvent: interaction }) => {
		await interaction.click(
			canvas.getByRole("button", { name: /^Disconnect .*git\.example\.org/u }),
		);
		await interaction.click(await screen.findByRole("button", { name: "Disconnect" }));
		await expect(args.onUnlink).toHaveBeenCalledWith(7);
	},
});
