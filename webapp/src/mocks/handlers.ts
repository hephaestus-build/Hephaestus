// URL patterns use the `*/path` wildcard so they match regardless of the API
// client's configured base URL: in the app the client points at
// `environment.serverUrl` (e.g. http://localhost:4200/api), while in Storybook the
// client is unconfigured and issues same-origin relative requests (`/user`).
// The leading `*` matches the optional `<scheme>://<host>` prefix.

import { HttpResponse, http, type PathParams } from "msw";

import type {
	AccountAiChoice,
	AccountAiChoiceRequest,
	Contributor,
	EmailStatus,
	EmergencyStop,
	FeedbackPlan,
	OffsetPageDtoFeedbackItem,
	PasskeyStatus,
	PersonalAiReadiness,
	Profile,
	ProductFeedbackSharing,
	ReviewAnswers,
	ReviewCalls,
	ReviewTrace,
	WorkspacePasskeyPolicy,
	InstanceTools,
	WorkspaceSetup,
	WorkCounts,
	WorkDurations,
} from "@/api/types.gen";
import type { Wire } from "@/lib/dates";

import { workspaceOnboarding } from "./fixtures/onboarding";

import {
	adminUsers,
	currentUser,
	exportPending,
	exportReady,
	identityProviders,
	linkedIdentities,
	sessions,
} from "./fixtures/auth";

// Per-export poll counter: the first status read returns PENDING, subsequent reads
// return READY — mirroring the async export job completing server-side.
const exportPolls = new Map<string, number>();

/** Body of `PATCH /admin/users/:id` — the only field the admin table sends. */
interface AdminUserPatch {
	appRole?: string;
}

function notFound() {
	return HttpResponse.json(
		{ type: "about:blank", title: "Not Found", status: 404 },
		{ status: 404, headers: { "Content-Type": "application/problem+json" } },
	);
}

/** A trace without content, so a test that does not ask for one shows the review's own list alone. */
const reviewTraceHandler = http.get(
	"*/workspaces/:workspaceSlug/practices/reviews/:reviewId/trace",
	({ params }) =>
		HttpResponse.json({
			reviewId: String(params.reviewId),
			status: "COMPLETE",
			contentState: "HIDDEN",
			audience: "OPERATIONAL",
			day: "2026-07-28T00:00:00Z",
			content: null,
		} satisfies Wire<ReviewTrace>),
);

/** The review sheet reads the call journal. By default it is empty. */
export const reviewCallsHandler = http.get(
	"*/workspaces/:workspaceSlug/practices/reviews/:reviewId/calls",
	({ params }) =>
		HttpResponse.json({
			reviewId: String(params.reviewId),
			contentState: "SHOWN",
			calls: [],
			workflows: [],
		} satisfies ReviewCalls),
);

export const handlers = [
	http.get("*/admin/email/status", () =>
		HttpResponse.json({ configured: true, waitingForRetry: 0 } satisfies EmailStatus),
	),
	http.get("*/admin/settings/emergency-stop", () =>
		HttpResponse.json({ engaged: false, etag: '"none"' } satisfies EmergencyStop),
	),
	http.get("*/workspaces/:workspaceSlug/practices/items/:itemId/feedback-plan", () =>
		HttpResponse.json({ n: 0, entries: [], canDecide: false } satisfies FeedbackPlan),
	),
	http.get("*/workspaces/:workspaceSlug/notices", () => HttpResponse.json([])),
	http.get("*/workspaces/:workspaceSlug/failed-events", () => HttpResponse.json({ content: [] })),
	http.get("*/admin/provider-resource-cleanup", () =>
		HttpResponse.json({ content: [], page: 0, size: 25, totalElements: 0, totalPages: 0 }),
	),
	http.get("*/workspaces/:workspaceSlug/connections/:connectionId/provider-resource-cleanup", () =>
		HttpResponse.json({ content: [], page: 0, size: 25, totalElements: 0, totalPages: 0 }),
	),
	http.get("*/workspaces/:workspaceSlug/work/items", () => HttpResponse.json({ content: [] })),
	http.get("*/workspaces/:workspaceSlug/work/counts", () =>
		HttpResponse.json({
			asOf: "2026-12-31T00:00:00Z",
			groups: [],
			moreGroups: false,
			incomplete: [],
		} satisfies Wire<WorkCounts>),
	),
	http.get("*/workspaces/:workspaceSlug/work/durations", ({ request }) =>
		HttpResponse.json({
			asOf: "2026-12-31T00:00:00Z",
			measure: new URL(request.url).searchParams.get("measure") ?? "merge",
			groups: [],
		} satisfies Wire<WorkDurations>),
	),
	http.get("*/user/passkeys", () =>
		HttpResponse.json({
			assuranceEnforced: true,
			protectionEnabled: false,
			recoveryRequired: false,
			instanceAdminRequired: true,
			workspaceAdminRequired: false,
			verified: false,
			credentials: [],
		} satisfies Wire<PasskeyStatus>),
	),
	http.get("*/workspaces/:workspaceSlug/passkey-policy", () =>
		HttpResponse.json({
			required: false,
			assuranceEnforced: true,
			instanceRequired: false,
		} satisfies Wire<WorkspacePasskeyPolicy>),
	),
	// MCP clients are off by default, so the endpoint does not exist.
	http.get("*/workspaces/:workspaceSlug/mcp-grants", () =>
		HttpResponse.json({ status: 404, title: "Not Found" }, { status: 404 }),
	),
	reviewCallsHandler,
	reviewTraceHandler,
	// No question asked by default, so the page of a Review shows no answers.
	http.get("*/workspaces/:workspaceSlug/practices/reviews/:reviewId/answers", () =>
		HttpResponse.json({ criteria: [], findings: [] } satisfies Wire<ReviewAnswers>),
	),
	// Feedback has no copy on the work by default, so the card read answers the uniform 404 and the
	// page shows no copy.
	http.get("*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/card", notFound),
	http.get("*/workspaces/:workspaceSlug/onboarding/me", () =>
		HttpResponse.json(workspaceOnboarding()),
	),
	http.get("*/workspaces/:workspaceSlug/tools", () => HttpResponse.json([])),
	http.get("*/workspaces/:workspaceSlug/setup", () =>
		HttpResponse.json({ open: false } satisfies WorkspaceSetup),
	),
	// The account's AI choice: unanswered by default, so no story or test inherits an answer.
	http.get("*/user/ai-choice", () =>
		HttpResponse.json({ choice: null, updatedAt: null } satisfies Wire<AccountAiChoice>),
	),
	// With no AI choice, Hephaestus cannot answer outside a workspace either.
	http.get("*/user/personal-ai", () =>
		HttpResponse.json({ readiness: "CHOOSE_AI" } satisfies PersonalAiReadiness),
	),
	http.get("*/user/settings", () => HttpResponse.json({ practiceFeedbackDeliveryEnabled: true })),
	http.get("*/user/profile", () =>
		HttpResponse.json({ goals: [], preferences: [] } satisfies Profile),
	),
	// Never restored: every signed-in page reads the notice, and no banner shows.
	http.get("*/user/restore-notice", () => new HttpResponse(null, { status: 204 })),
	http.put<PathParams, AccountAiChoiceRequest>("*/user/ai-choice", async ({ request }) => {
		const body = await request.json();
		return HttpResponse.json({
			choice: body.choice,
			updatedAt: new Date().toISOString(),
		} satisfies Wire<AccountAiChoice>);
	}),
	http.get("*/user", () => HttpResponse.json(currentUser)),
	// The app chrome reads these on every signed-in page. The defaults describe an instance with
	// nothing configured and nothing waiting; a test of one of these surfaces installs its own answer.
	http.get("*/admin/product-feedback", () =>
		HttpResponse.json({
			content: [],
			page: 0,
			size: 1,
			totalElements: 0,
			totalPages: 0,
		} satisfies OffsetPageDtoFeedbackItem),
	),
	http.get("*/api/tools", () => HttpResponse.json({ available: [] } satisfies InstanceTools)),
	http.get("*/contributors", () => HttpResponse.json([] satisfies Contributor[])),
	// No public repository: the composer asks nothing, and settings shows no product feedback section.
	http.get("*/product-feedback/sharing", () =>
		HttpResponse.json({
			filesToGitHub: false,
			mention: false,
		} satisfies Wire<ProductFeedbackSharing>),
	),
	http.get("*/product-feedback/mine", () => HttpResponse.json([])),
	http.get("*/user/notification-preferences", () =>
		HttpResponse.json({
			productFeedback: false,
			productFeedbackUpdates: true,
			workspaceAlerts: false,
			emailAvailable: true,
			deliveryConfigured: true,
			etag: '"0-0-0"',
		}),
	),
	http.get("*/user/consent", () => HttpResponse.json(currentUser.consent)),
	// Mirror the server contract: the confirmation header MUST equal the caller's
	// account id, else 400. A `"true"`-style placeholder must NOT pass — that mismatch
	// is exactly the regression a unconditional-204 mock would hide.
	http.delete("*/user", ({ request }) =>
		request.headers.get("X-Confirm-Delete") === String(currentUser.id)
			? new HttpResponse(null, { status: 204 })
			: new HttpResponse(null, { status: 400 }),
	),

	// The Statistics page is off unless a test or story turns it on.
	http.get("*/public/usage", () => notFound()),
	http.get("*/admin/settings/public-usage", () =>
		HttpResponse.json({ allowed: false, chosen: true }),
	),
	// The operator has said nothing yet, and no workspace has its own support resources.
	http.get("*/operator", () => HttpResponse.json({})),
	http.get("*/workspaces/:workspaceSlug/support-resources", () => HttpResponse.json({})),
	http.get("*/admin/settings/operator", () =>
		HttpResponse.json({ etag: '"0"' }, { headers: { ETag: '"0"' } }),
	),
	// The data belongs to this server's address unless a test says so.
	http.get("*/admin/settings/public-address", () =>
		HttpResponse.json({
			configuredAddress: "https://hephaestus.example.org",
			storedAddress: "https://hephaestus.example.org",
			state: "ALLOWED",
			etag: '"0"',
		}),
	),
	// No restore has held sends unless a test says so.
	http.get("*/admin/restore-barrier", () =>
		HttpResponse.json({
			state: "NONE",
			counts: [],
			someNotListed: false,
			sends: { content: [] },
		}),
	),

	http.get("*/identity-providers", () => HttpResponse.json(identityProviders)),
	http.get("*/user/identities", () => HttpResponse.json(linkedIdentities)),

	http.get("*/user/sessions", () => HttpResponse.json(sessions)),
	http.delete("*/user/sessions/:sessionId", () => new HttpResponse(null, { status: 204 })),
	// Revoke-all-others (no path param) — registered after the `:sessionId` route so the
	// more specific match wins for single-session revocation.
	http.delete("*/user/sessions", () => new HttpResponse(null, { status: 204 })),

	http.post("*/user/exports", () => {
		exportPolls.delete(String(exportPending.id));
		return HttpResponse.json({ id: exportPending.id, status: "PENDING" }, { status: 202 });
	}),
	// Records delivered for an access request: none by default, so no story or test inherits one.
	http.get("*/user/person-data-deliveries", () => HttpResponse.json([])),
	http.get("*/user/exports/:id/download", () =>
		HttpResponse.json(
			{ account: currentUser, exportedAt: "2026-05-29T10:00:05Z" },
			{ headers: { "Content-Disposition": 'attachment; filename="hephaestus-export.json"' } },
		),
	),
	http.get("*/user/exports/:id", ({ params }) => {
		const key = String(params.id);
		const count = (exportPolls.get(key) ?? 0) + 1;
		exportPolls.set(key, count);
		return HttpResponse.json(count <= 1 ? exportPending : exportReady);
	}),

	http.get("*/admin/instance/integration-apps", () =>
		HttpResponse.json({ providers: [], apps: [] }),
	),
	http.get("*/admin/installation-apps", () => HttpResponse.json([])),
	http.get("*/admin/integration-apps", () => HttpResponse.json({ providers: [], apps: [] })),
	http.get("*/workspaces/:workspaceSlug/integration-apps", () =>
		HttpResponse.json({ providers: [], apps: [] }),
	),
	http.get("*/admin/organizations", () =>
		HttpResponse.json({
			content: [
				{ id: 1, name: "Central", host: "central.example.org", state: "ACTIVE", first: true },
			],
			page: 0,
			size: 50,
			totalElements: 1,
			totalPages: 1,
		}),
	),
	http.get("*/admin/users", () =>
		HttpResponse.json({
			content: adminUsers,
			page: 0,
			size: 25,
			totalElements: adminUsers.length,
			totalPages: 1,
		}),
	),
	http.patch<PathParams, AdminUserPatch>("*/admin/users/:id", async ({ request, params }) => {
		const body = await request.json().catch((): AdminUserPatch => ({}));
		// Any id echoes a user back, so a story can PATCH a row the fixture list does not carry.
		const [fallback] = adminUsers;
		const existing = adminUsers.find((u) => String(u.id) === String(params.id)) ?? fallback;
		if (!existing) {
			return new HttpResponse(null, { status: 404 });
		}
		return HttpResponse.json({ ...existing, appRole: body.appRole ?? existing.appRole });
	}),
];

// Spread one override into a story's `parameters.msw.handlers`, or pass it to `server.use(...)` in a
// test, to flip a single endpoint without redefining the whole default set.

/** `GET /user` -> 401, for logged-out / session-expired states. */
export const unauthenticatedUser = http.get(
	"*/user",
	() => new HttpResponse(null, { status: 401 }),
);

/** A signed-in account that has not answered the first-login notice yet, as its identity and the notice say. */
const outstanding = { ...currentUser.consent, completed: false };
export const consentOutstanding = [
	http.get("*/user", () => HttpResponse.json({ ...currentUser, consent: outstanding })),
	http.get("*/user/consent", () => HttpResponse.json(outstanding)),
];
