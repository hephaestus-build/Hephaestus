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
	FeatureFlags,
	HomeActivity,
	HomeFeedbackList,
	HomePlans,
	OffsetPageDtoFeedbackItem,
	PasskeyStatus,
	PersonalAiReadiness,
	PersonalGoal,
	ProductFeedbackSharing,
	ReviewFileCoverage,
	ReviewSteps,
	ReviewTrace,
	WorkspacePasskeyPolicy,
	WorkspaceProviders,
	WorkspaceSetup,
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

/** Every review sheet reads which files the review covered; by default it planned none. */
export const reviewCoverageHandler = http.get(
	"*/workspaces/:workspaceSlug/practices/reviews/:reviewId/coverage",
	({ params }) =>
		HttpResponse.json({
			reviewId: String(params.reviewId),
			status: "COMPLETED",
			practices: [],
			files: [],
			fileCount: 0,
			truncated: false,
			excluded: [],
			excludedCount: 0,
			excludedTruncated: false,
		} satisfies ReviewFileCoverage),
);

/** Every review sheet reads the steps of the review; by default its program stored none. */
export const reviewStepsHandler = http.get(
	"*/workspaces/:workspaceSlug/practices/reviews/:reviewId/steps",
	({ params }) =>
		HttpResponse.json({
			reviewId: String(params.reviewId),
			contentState: "SHOWN",
			steps: [],
		} satisfies ReviewSteps),
);

export const handlers = [
	http.get("*/admin/email/status", () =>
		HttpResponse.json({ configured: true, waitingForRetry: 0 } satisfies EmailStatus),
	),
	http.get("*/admin/failed-events", () => HttpResponse.json({ content: [] })),
	http.get("*/workspaces/:workspaceSlug/failed-events", () => HttpResponse.json({ content: [] })),
	http.get("*/admin/provider-resource-cleanup", () =>
		HttpResponse.json({ content: [], page: 0, size: 25, totalElements: 0, totalPages: 0 }),
	),
	http.get("*/workspaces/:workspaceSlug/connections/:connectionId/provider-resource-cleanup", () =>
		HttpResponse.json({ content: [], page: 0, size: 25, totalElements: 0, totalPages: 0 }),
	),
	http.get("*/workspaces/:workspaceSlug/sync/progress", () =>
		HttpResponse.json({ syncing: false }),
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
	reviewCoverageHandler,
	reviewStepsHandler,
	reviewTraceHandler,
	// Feedback has no copy on the work by default, so the card read answers the uniform 404 and the
	// page shows no copy.
	http.get("*/workspaces/:workspaceSlug/practices/feedback/:feedbackId/card", notFound),
	http.get("*/workspaces/:workspaceSlug/onboarding/me", () =>
		HttpResponse.json(workspaceOnboarding()),
	),
	http.get("*/workspaces/:workspaceSlug/overview/attention", () => HttpResponse.json(false)),
	http.get("*/workspaces/:workspaceSlug/overview", () =>
		HttpResponse.json({
			checkedAt: "2026-12-28T08:02:00Z",
			reviews: { automatic: true, onRequest: true, sourceReady: true, faults: [] },
			feedback: { paused: false, automatic: true, onRequest: false, workCopyEnabled: true },
			models: {
				reviewReady: true,
				chatReady: true,
				reviewNeedsBudget: false,
				budgetReached: false,
				unpricedUsage: false,
				reviewUnavailable: false,
				chatUnavailable: false,
			},
			integrations: { connected: ["GITHUB"], faults: [] },
			silentMode: false,
			commentDelivery: { failed: false, unconfirmed: false },
			practicesChosen: true,
			firstReviewAvailable: true,
			practiceUpdates: { total: 0 },
		}),
	),
	http.get("*/workspaces/:workspaceSlug/work-options", () => HttpResponse.json({ kinds: [] })),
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
	http.get("*/user/home/activity", () =>
		HttpResponse.json({ hasNew: false, unavailable: [] } satisfies HomeActivity),
	),
	http.get("*/user/home/feedback", () =>
		HttpResponse.json({
			scopes: [],
			page: { content: [] },
			unavailable: [],
		} satisfies HomeFeedbackList),
	),
	http.get("*/user/home/plans", () =>
		HttpResponse.json({ plans: [], unavailable: [] } satisfies HomePlans),
	),
	http.get("*/user/personal-goal", () => HttpResponse.json({ revision: 0 } satisfies PersonalGoal)),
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
	http.get("*/user/features", () =>
		HttpResponse.json({
			PAGE_EXPERIENCE_METRICS: false,
			PAGE_TOOLS: false,
		} satisfies FeatureFlags),
	),
	http.get("*/admin/product-feedback", () =>
		HttpResponse.json({
			content: [],
			page: 0,
			size: 1,
			totalElements: 0,
			totalPages: 0,
		} satisfies OffsetPageDtoFeedbackItem),
	),
	http.get("*/workspaces/providers", () =>
		HttpResponse.json({ available: [] } satisfies WorkspaceProviders),
	),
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

	// Nothing is published unless a test or story says so, and an unknown workspace answers as a
	// private one does.
	http.get("*/public/workspaces/:slug/activity", () => notFound()),
	http.get("*/user/public-activity/workspaces/:slug/onboarding", () => notFound()),
	http.get("*/user/public-activity", () => HttpResponse.json({ visible: true })),
	// Hephaestus in numbers is off unless a test or story turns it on.
	http.get("*/public/usage", () => notFound()),
	http.get("*/admin/settings/public-usage", () =>
		HttpResponse.json({ allowed: false, withdrawals: [] }),
	),
	// The operator has said nothing yet, and no workspace has its own support resources.
	http.get("*/operator", () => HttpResponse.json({ notEmployer: false })),
	http.get("*/workspaces/:workspaceSlug/support-resources", () => HttpResponse.json({})),
	http.get("*/admin/settings/operator", () =>
		HttpResponse.json({ notEmployer: false, etag: '"0"' }, { headers: { ETag: '"0"' } }),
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
