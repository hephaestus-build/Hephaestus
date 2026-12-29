import { HttpResponse, http } from "msw";

import type {
	CatalogOrigin,
	FeedbackModeAssignment,
	Practice,
	PracticeDefinition,
	PracticeGroup,
	PracticeGuidanceDto,
} from "@/api/types.gen";
import { mockDefinitionOptions } from "@/areas/practices/admin/practice-editor/fixtures";
import { practiceGroup } from "@/areas/practices/admin/practices/fixtures";
import type { Wire } from "@/lib/dates";
import { mockPracticeOf, mockAdmin, OWN_ORIGIN } from "@/mocks/fixtures/practice";
import { ownMembership, workspaceListItem } from "@/mocks/fixtures/workspaces";
import { ACROSS_WORKSPACE_TILES } from "@/stories/practices-across-the-workspace-story-data";
import { toWire } from "@/test/to-wire";

const FOLLOWS_WORKSPACE: FeedbackModeAssignment = {
	effective: "AUTOMATIC",
	override: null,
	source: "WORKSPACE",
	workCopyEnabled: true,
	workCopyInEffect: true,
};

interface WirePracticeInput {
	slug: string;
	definition: PracticeDefinition;
	kind?: string;
	groupSlug?: string | null;
	position?: number;
	versionId?: string;
	versionNumber?: number;
	catalogOrigin?: CatalogOrigin;
}

export function wirePractice({
	slug,
	definition,
	kind = "scm.pull_request",
	groupSlug = null,
	position = 0,
	versionId = "501",
	versionNumber = 1,
	catalogOrigin = OWN_ORIGIN,
}: WirePracticeInput): Wire<Practice> {
	return toWire({
		...mockPracticeOf({
			id: "50",
			slug,
			kind,
			groupSlug,
			position,
			definition,
			feedbackMode: FOLLOWS_WORKSPACE,
			catalogOrigin,
			version: {
				id: versionId,
				number: versionNumber,
				reviewDigest: `sha256:${versionId}`,
				createdAt: new Date("2026-10-01T09:00:00Z"),
				createdBy: mockAdmin,
				sourceCommit: null,
			},
		}),
		createdAt: new Date("2026-09-01T09:00:00Z"),
		updatedAt: new Date("2026-10-01T09:00:00Z"),
	});
}

export function wireGroup(
	slug: string,
	name: string,
	overrides: Partial<Wire<PracticeGroup>> = {},
): Wire<PracticeGroup> {
	return {
		...toWire(
			practiceGroup({
				id: "60",
				slug,
				name,
				createdAt: new Date("2026-09-01T09:00:00Z"),
			}),
		),
		...overrides,
	};
}

/** Install defaults first; tests prepend their specific overrides through server.use. */
export function practiceSetupHandlers() {
	return [
		http.get("*/workspaces/:workspaceSlug/members/me", () =>
			HttpResponse.json(ownMembership("ADMIN")),
		),
		http.get("*/workspaces", () => HttpResponse.json([workspaceListItem("acme")])),
		http.get(
			"*/workspaces/:workspaceSlug/conversation",
			() => new HttpResponse(null, { status: 404 }),
		),
		http.get("*/workspaces/:workspaceSlug/practices/feedback-modes", () =>
			HttpResponse.json({
				automatic: 1,
				automaticWorkCopyOff: 0,
				defaultMode: "AUTOMATIC",
				defaultModeChosen: true,
				defaultWorkCopyEnabled: true,
				off: 0,
				onRequest: 0,
			}),
		),
		http.get("*/workspaces/:workspaceSlug/feedback-settings", () =>
			HttpResponse.json({ etag: '"1"', deliveryStatus: "ACTIVE" }),
		),
		http.get("*/workspaces/:workspaceSlug/practices/tiles", () =>
			HttpResponse.json(ACROSS_WORKSPACE_TILES),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/overview", ({ request }) => {
			const range = new URL(request.url).searchParams;
			return HttpResponse.json({
				bucket: "DAY",
				from: range.get("from"),
				to: range.get("to"),
				practices: [],
				workKinds: {},
				failedReviews: {},
				failedFeedback: {},
				withheldFeedback: {},
				results: null,
				resultsMarkedIncorrect: 0,
				feedback: null,
				reviews: { cancelled: 0, complete: 0, failed: 0, partial: 0, queued: 0, running: 0 },
				buckets: [],
			});
		}),
		http.get("*/workspaces/:workspaceSlug/practices/results", () =>
			HttpResponse.json({ content: [], page: 0, size: 25, totalElements: 0, totalPages: 0 }),
		),
		http.get("*/workspaces/:workspaceSlug/practice-pages", () => HttpResponse.json([])),
		http.get(
			"*/workspaces/:workspaceSlug/practice-pages/50",
			() => new HttpResponse(null, { status: 404 }),
		),
		http.get("*/workspaces/:workspaceSlug/practices/workspace-overview", () =>
			HttpResponse.json({
				groups: [],
				includesEarlierReviews: false,
				openFeedback: { yours: 0, middle: null },
			}),
		),
		http.get("*/workspaces/:workspaceSlug/practice-pages/50/files", () =>
			HttpResponse.json({ "practice.md": "# Explain the change" }),
		),
		http.get("*/workspaces/:workspaceSlug/practices/items", () =>
			HttpResponse.json({ content: [], page: 0, size: 25, totalElements: 0, totalPages: 0 }),
		),
		http.get("*/workspaces/:workspaceSlug/practice-trials", () =>
			HttpResponse.json({ content: [], page: 0, size: 25, totalElements: 0, totalPages: 0 }),
		),
		http.get("*/workspaces/:workspaceSlug/practice-catalog/adoption", () =>
			HttpResponse.json({ groups: [], practices: [] }),
		),
		http.get("*/workspaces/:workspaceSlug/practice-pages/admin", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/results", () =>
			HttpResponse.json({ content: [], page: 0, size: 25, totalElements: 0, totalPages: 0 }),
		),
		http.get("*/workspaces/:workspaceSlug/practices/reviews/by-practice", ({ request }) => {
			const range = new URL(request.url).searchParams;
			return HttpResponse.json({ from: range.get("from"), to: range.get("to"), practices: [] });
		}),
		http.get("*/workspaces/:workspaceSlug/practice-groups", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/practices/:practiceSlug/workflow", ({ params }) =>
			HttpResponse.json({
				practiceSlug: params.practiceSlug,
				practiceState: "ACTIVE",
				expectedVersionId: "501",
				choices: [],
				changedFields: [],
				targets: [],
			}),
		),
		http.get("*/workspaces/:workspaceSlug/practice-drafts/proposals", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/practices", () => HttpResponse.json([])),
		http.get("*/workspaces/:workspaceSlug/practices/definition-options", () =>
			HttpResponse.json(mockDefinitionOptions),
		),
		http.get("*/workspaces/:workspaceSlug/practices/releases", () => HttpResponse.json([])),
	];
}

export function practicesHandlers(practices: Wire<Practice>[]) {
	return [
		http.get("*/workspaces/:workspaceSlug/practice-pages/admin", () =>
			HttpResponse.json(practices),
		),
		http.get("*/workspaces/:workspaceSlug/practice-pages/:id/admin", ({ params }) => {
			const practice = practices.find((entry) => entry.id === params.id);
			return practice ? HttpResponse.json(practice) : new HttpResponse(null, { status: 404 });
		}),
		http.get("*/workspaces/:workspaceSlug/practices/:slug/versions", ({ params }) =>
			HttpResponse.json(
				practices
					.filter((entry) => entry.slug === params.slug)
					.map((entry) => entry.currentVersion),
			),
		),
		http.get("*/workspaces/:workspaceSlug/practices", () => HttpResponse.json(practices)),
		http.get("*/workspaces/:workspaceSlug/practices/definition-options", () =>
			HttpResponse.json(mockDefinitionOptions),
		),
		http.get("*/workspaces/:workspaceSlug/practices/releases", () => HttpResponse.json([])),
	];
}

export function wireGuidance(
	practiceSlug: string,
	guide: string | null,
): Wire<PracticeGuidanceDto> {
	return {
		practiceSlug,
		visual: null,
		guide: guide === null ? null : { markdown: guide, figures: {} },
	};
}
