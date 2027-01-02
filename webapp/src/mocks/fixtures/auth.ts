import { exampleWireReference } from "@/stories/integrations/test-data";
// Realistic fixtures for the native-auth endpoints (ADR 0017), shared by the MSW
// handlers and available for per-story overrides. Shapes mirror the generated
// `src/api/types.gen.ts` views so stories render against the real component code
// paths. Date fields are typed through `Wire<…>` because that is what a response
// carries: ISO strings, never revived `Date` objects.

import type {
	AccountDeletion,
	AdminAccountView,
	CurrentUserView,
	ExportStatus,
	IdentityProviderView,
	IdentityView,
	SessionView,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

/** The answer to the deletion of the signed-in account. */
export const acceptedDeletion: AccountDeletion = {
	reference: "3b0c0a52-6a5d-4c56-9d0e-0a6f4f6f2f0e",
	emailFollows: true,
};

export const currentUser: CurrentUserView = {
	id: 42,
	username: "octocat",
	displayName: "The Octocat",
	primaryEmail: "octocat@example.com",
	avatarUrl: "https://avatars.githubusercontent.com/u/583231?v=4",
	profileUrl: "https://github.com/octocat",
	appRole: "APP_ADMIN",
	roles: ["app_admin", "organization_admin"],
	status: "ACTIVE",
	// Uppercase to match the server, which serializes GitProviderType.name() (GITHUB/GITLAB).
	identityProvider: "GITHUB",
	gitProviderId: "583231",
	linkedProviders: [
		{ serverId: 11, type: "GITHUB", serverUrl: "https://github.com" },
		{ serverId: 12, type: "GITLAB", serverUrl: "https://gitlab.lrz.de" },
	],
	consent: { completed: true, noticeVersion: "2027-01-01", participateInResearch: false },
};

export const identityProviders: IdentityProviderView[] = [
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
		baseUrl: "https://gitlab.lrz.de",
	},
];

export const linkedIdentities: Wire<IdentityView>[] = [
	{
		id: 1,
		serverId: 11,
		providerType: "GITHUB",
		use: "SIGN_IN",
		canDisconnect: true,
		username: "octocat",
		displayName: "The Octocat",
		reference: exampleWireReference({
			provider: "GITHUB",
			kind: "person",
			id: "583231",
			nativeLabel: "octocat",
			title: "The Octocat",
		}),
		subject: "583231",
		avatarUrl: "https://avatars.githubusercontent.com/u/583231?v=4",
		lastLoginAt: "2026-05-20T10:00:00Z",
	},
	{
		id: 2,
		serverId: 12,
		providerType: "GITLAB",
		use: "SIGN_IN",
		canDisconnect: true,
		username: "octocat-lrz",
		displayName: "Octo (LRZ)",
		reference: exampleWireReference({
			provider: "GITLAB",
			kind: "person",
			id: "991122",
			nativeLabel: "octocat-lrz",
			title: "Octo (LRZ)",
		}),
		subject: "991122",
		lastLoginAt: "2026-04-02T08:30:00Z",
	},
];

export const sessions: Wire<SessionView>[] = [
	{
		sessionId: "sess-current-001",
		client: "WEB",
		scopes: [],
		current: true,
		userAgent: "Chrome 124 on macOS",
		ip: "192.0.2.10",
		issuedAt: "2026-05-29T09:00:00Z",
		expiresAt: "2026-06-29T09:00:00Z",
	},
	{
		sessionId: "sess-other-002",
		client: "WEB",
		scopes: [],
		current: false,
		userAgent: "Firefox 126 on Ubuntu",
		ip: "198.51.100.23",
		issuedAt: "2026-05-25T14:12:00Z",
		expiresAt: "2026-06-25T14:12:00Z",
	},
	{
		sessionId: "sess-other-003",
		client: "WEB",
		scopes: [],
		current: false,
		userAgent: "Mobile Safari on iOS 18",
		ip: "203.0.113.77",
		issuedAt: "2026-05-21T07:45:00Z",
		expiresAt: "2026-06-21T07:45:00Z",
	},
	{
		sessionId: "sess-extension-004",
		client: "BROWSER_EXTENSION",
		scopes: [],
		current: false,
		userAgent:
			"Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/154.0.0.0 Safari/537.36",
		ip: "192.0.2.10",
		issuedAt: "2026-05-29T09:05:00Z",
		expiresAt: "2026-06-05T09:05:00Z",
	},
];

export const adminUsers: AdminAccountView[] = [
	{
		id: 42,
		displayName: "The Octocat",
		primaryEmail: "octocat@example.com",
		organizationAdmin: false,
		appRole: "APP_ADMIN",
		status: "ACTIVE",
	},
	{
		id: 7,
		displayName: "Ada Lovelace",
		primaryEmail: "ada@example.com",
		organizationAdmin: false,
		appRole: "USER",
		status: "ACTIVE",
	},
	{
		id: 99,
		displayName: "Blocked Sam",
		primaryEmail: "sam@example.com",
		organizationAdmin: false,
		appRole: "USER",
		status: "BLOCKED",
	},
];

// Sequential export-status snapshots: PENDING on first poll, READY afterwards so a
// story / test exercising the DangerZone export flow sees the state transition.
export const exportPending: Wire<ExportStatus> = {
	id: 9001,
	status: "PENDING",
	requestedAt: "2026-05-29T10:00:00Z",
};

export const exportReady: Wire<ExportStatus> = {
	id: 9001,
	status: "READY",
	requestedAt: "2026-05-29T10:00:00Z",
	completedAt: "2026-05-29T10:00:05Z",
	expiresAt: "2026-06-05T10:00:05Z",
};
