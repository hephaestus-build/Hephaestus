import type {
	AccountRef,
	CatalogOrigin,
	FeedbackModeAssignment,
	Practice,
	PracticeState,
	PracticeVersion,
	PracticeDefinition,
	PracticeDefinitionOptions,
	PracticeItemTypeOption,
	ReadSourceOption,
	ReviewedBy,
} from "@/api/types.gen";
import type { FeedbackMode } from "@/lib/practice-feedback-mode";

type ReviewFields = Pick<PracticeDefinition, "reviewOn" | "about" | "reads" | "appliesWhen">;

export const MOCK_SOURCE_CONTRACT = "3.0.0";

export const mockPullRequestReviewedBy = {
	by: "HEPHAESTUS",
	humanReason: null,
	limits: [
		{
			code: "RUNTIME_BEHAVIOR_NOT_OBSERVED",
			description: "Repository evidence does not establish behavior in a deployed runtime.",
		},
	],
} satisfies ReviewedBy;

export const mockPullRequestReviewFields = {
	reviewOn: {
		events: ["scm.pull_request.opened", "scm.pull_request.ready", "scm.pull_request.synchronized"],
		state: { draftStatus: ["NOT_DRAFT"] },
	},
	about: "AUTHOR",
	appliesWhen: null,
	reads: {
		contract: MOCK_SOURCE_CONTRACT,
		sources: [
			{ source: "scm.pull-request.comments", need: "REQUIRED" },
			{ source: "scm.pull-request.core", need: "REQUIRED" },
			{ source: "scm.pull-request.diff", need: "REQUIRED" },
		],
	},
} satisfies ReviewFields;

export const mockMergeReviewFields = {
	reviewOn: { events: ["scm.pull_request.merged"], state: {} },
	about: "AUTHOR",
	appliesWhen: null,
	reads: {
		contract: MOCK_SOURCE_CONTRACT,
		sources: [
			{ source: "scm.pull-request.core", need: "REQUIRED" },
			{ source: "scm.repository.tree", need: "OPTIONAL" },
			{ source: "scm.review-threads", need: "COMPLETE" },
		],
	},
} satisfies ReviewFields;

export const mockIssueReviewFields = {
	reviewOn: { events: ["scm.issue.opened", "scm.issue.updated"], state: {} },
	about: "AUTHOR",
	appliesWhen: null,
	reads: {
		contract: MOCK_SOURCE_CONTRACT,
		sources: [
			{ source: "scm.issue.comments", need: "REQUIRED" },
			{ source: "scm.issue.core", need: "REQUIRED" },
		],
	},
} satisfies ReviewFields;

function readSource(source: string, label: string): ReadSourceOption {
	return {
		source,
		label,
		needs: ["REQUIRED", "COMPLETE", "OPTIONAL"],
		citation: { side: "FORBIDDEN", commit: "FORBIDDEN" },
	};
}

const SCM_PROVIDERS = [
	"GITHUB",
	"GITLAB",
] satisfies PracticeItemTypeOption["events"][number]["raisedBy"];

export const mockPracticeDefinitionOptions = {
	sourceContract: MOCK_SOURCE_CONTRACT,
	itemTypes: [
		{
			kind: "scm.pull_request",
			label: "Pull or merge request",
			events: [
				{
					name: "scm.pull_request.opened",
					label: "Opened",
					recommended: true,
					connected: true,
					raisedBy: SCM_PROVIDERS,
				},
				{
					name: "scm.pull_request.ready",
					label: "Marked ready for review",
					recommended: true,
					connected: true,
					raisedBy: SCM_PROVIDERS,
				},
				{
					name: "scm.pull_request.synchronized",
					label: "New commits pushed",
					recommended: true,
					connected: true,
					raisedBy: SCM_PROVIDERS,
				},
				{
					name: "scm.pull_request.edited",
					label: "Title or description edited",
					recommended: false,
					connected: true,
					raisedBy: SCM_PROVIDERS,
				},
				{
					name: "scm.pull_request.merged",
					label: "Merged",
					recommended: false,
					connected: true,
					raisedBy: SCM_PROVIDERS,
				},
				{
					name: "scm.pull_request.closed",
					label: "Closed without merging",
					recommended: false,
					connected: true,
					raisedBy: SCM_PROVIDERS,
				},
			],
			aboutRoles: ["AUTHOR", "ASSIGNEE", "MERGER"],
			readSources: [
				readSource("scm.pull-request.core", "Pull request details"),
				readSource("scm.pull-request.checks", "CI checks and merge status"),
				{
					source: "scm.pull-request.diff",
					label: "Code changes",
					needs: ["REQUIRED", "COMPLETE", "OPTIONAL"],
					citation: { side: "REQUIRED", commit: "OPTIONAL" },
				},
				readSource("scm.pull-request.comments", "Inline review comments"),
				{
					source: "scm.repository.tree",
					label: "Repository files and history",
					needs: ["REQUIRED", "COMPLETE", "OPTIONAL"],
					citation: { side: "FORBIDDEN", commit: "OPTIONAL" },
				},
				{
					source: "scm.linked-work-items",
					label: "Linked work items",
					needs: ["REQUIRED", "OPTIONAL"],
					citation: { side: "FORBIDDEN", commit: "FORBIDDEN" },
				},
				readSource("scm.review-threads", "Review threads and decisions"),
				readSource("scm.general-review-comments", "General review comments"),
			],
			reviewOnStateDimensions: [
				{
					name: "draftStatus",
					label: "Draft status",
					values: [
						{ value: "DRAFT", label: "Draft" },
						{ value: "NOT_DRAFT", label: "Not draft" },
					],
				},
				{
					name: "state",
					label: "State",
					values: [
						{ value: "OPEN", label: "Open" },
						{ value: "CLOSED", label: "Closed" },
						{ value: "MERGED", label: "Merged" },
					],
				},
			],
			scanSupported: true,
			feedbackOnWork: true,
			scanItemKinds: ["scm.file"],
			applicabilityClauses: ["CHANGED_PATH", "DIFF_CONTAINS", "HAS_ITEMS"],
			applicabilitySources: [
				readSource("scm.review-threads", "Review threads"),
				readSource("scm.review-decision-bodies", "Review decision bodies"),
				readSource("scm.inline-review-comments", "Inline review comments"),
				readSource("scm.general-review-comments", "General review comments"),
			],
		},
		{
			kind: "scm.issue",
			label: "Issue",
			events: [
				{
					name: "scm.issue.opened",
					label: "Opened",
					recommended: true,
					connected: true,
					raisedBy: SCM_PROVIDERS,
				},
				{
					name: "scm.issue.updated",
					label: "Details changed",
					recommended: true,
					connected: true,
					raisedBy: SCM_PROVIDERS,
				},
				{
					name: "scm.issue.closed",
					label: "Closed",
					recommended: false,
					connected: true,
					raisedBy: SCM_PROVIDERS,
				},
			],
			aboutRoles: ["AUTHOR", "ASSIGNEE"],
			readSources: [
				readSource("scm.issue.core", "Issue details"),
				readSource("scm.issue.comments", "Issue comments"),
			],
			reviewOnStateDimensions: [
				{
					name: "state",
					label: "State",
					values: [
						{ value: "OPEN", label: "Open" },
						{ value: "CLOSED", label: "Closed" },
					],
				},
			],
			scanSupported: false,
			feedbackOnWork: false,
			scanItemKinds: [],
			applicabilityClauses: [],
			applicabilitySources: [],
		},
		{
			kind: "chat.thread",
			label: "Conversation thread",
			events: [
				{
					name: "chat.thread.settled",
					label: "Discussion settled",
					recommended: true,
					connected: true,
					raisedBy: [],
				},
			],
			aboutRoles: ["AUTHOR"],
			readSources: [readSource("slack.conversation.thread", "Slack thread")],
			reviewOnStateDimensions: [],
			scanSupported: false,
			feedbackOnWork: false,
			scanItemKinds: [],
			applicabilityClauses: [],
			applicabilitySources: [],
		},
		{
			kind: "docs.document",
			label: "Document",
			events: [
				{
					name: "docs.document.published",
					label: "Published",
					recommended: true,
					connected: true,
					raisedBy: ["OUTLINE"],
				},
				{
					name: "docs.document.updated",
					label: "Content changed",
					recommended: true,
					connected: true,
					raisedBy: ["OUTLINE"],
				},
				{
					name: "docs.document.archived",
					label: "Archived",
					recommended: false,
					connected: true,
					raisedBy: ["OUTLINE"],
				},
			],
			aboutRoles: ["AUTHOR"],
			readSources: [readSource("docs.document.core", "Document under review")],
			reviewOnStateDimensions: [
				{
					name: "state",
					label: "State",
					values: [
						{ value: "ACTIVE", label: "Active" },
						{ value: "ARCHIVED", label: "Archived" },
					],
				},
			],
			scanSupported: false,
			feedbackOnWork: false,
			scanItemKinds: [],
			applicabilityClauses: [],
			applicabilitySources: [],
		},
	],
} satisfies PracticeDefinitionOptions;

// Look up kinds by name so adding one cannot repoint a fixture by array position.
function itemTypeOf(kind: string): PracticeItemTypeOption {
	const itemType = mockPracticeDefinitionOptions.itemTypes.find(
		(candidate) => candidate.kind === kind,
	);
	if (!itemType) {
		throw new Error(`No item type fixture for ${kind}`);
	}
	return itemType;
}

export const mockPullRequestItemType = itemTypeOf("scm.pull_request");
export const mockIssueItemType = itemTypeOf("scm.issue");
export const mockDocumentItemType = itemTypeOf("docs.document");

/**
 * A complete pull request definition, reviewed by Hephaestus, with the given fields replaced. Every
 * field is spelled out, so a fixture never borrows a default the server does not have.
 */
export function definitionOf(overrides: Partial<PracticeDefinition> = {}): PracticeDefinition {
	return {
		name: "Keep the change reviewable",
		reviewOn: {
			events: ["scm.pull_request.opened", "scm.pull_request.ready"],
			state: { draftStatus: ["NOT_DRAFT"] },
		},
		appliesWhen: null,
		about: "AUTHOR",
		reads: {
			contract: MOCK_SOURCE_CONTRACT,
			sources: [
				{ source: "scm.pull-request.core", need: "REQUIRED" },
				{ source: "scm.pull-request.diff", need: "REQUIRED" },
				{ source: "scm.repository.tree", need: "OPTIONAL" },
			],
		},
		reviewedBy: { by: "HEPHAESTUS", humanReason: null, limits: [] },
		criteria: "Keep each change small enough to review in one sitting.",
		script: null,
		scan: null,
		lineNotes: true,
		questions: null,
		guidance: {
			whyItMatters: "Small changes are easier to review.",
			whatGoodLooksLike: "One change with one clear purpose.",
			goingWell: "You keep each change small enough to review in one sitting.",
			visual: null,
			guide: null,
		},
		...overrides,
	};
}

// Prop fixtures use Dates because they bypass the generated response transformer.

export const mockAdmin: AccountRef = {
	id: "7",
	displayName: "Ada Lovelace",
	status: "ACTIVE",
	identities: [{ provider: "GITHUB", login: "ada", displayName: "Ada Lovelace" }],
};

export function inheritedFeedbackMode(
	effective: FeedbackMode = "AUTOMATIC",
	source: "WORKSPACE" = "WORKSPACE",
	workCopyInEffect = true,
): FeedbackModeAssignment {
	return { effective, override: null, source, workCopyEnabled: true, workCopyInEffect };
}

export function chosenFeedbackMode(
	effective: FeedbackMode,
	source: "PRACTICE" = "PRACTICE",
): FeedbackModeAssignment {
	return { effective, override: effective, source, workCopyEnabled: true, workCopyInEffect: true };
}

export const OWN_ORIGIN: CatalogOrigin = {
	catalogSlug: null,
	state: "YOURS",
	localEdits: [],
	offeredDigest: null,
};

export function catalogOrigin(
	catalogSlug: string,
	state: CatalogOrigin["state"] = "FROM_HEPHAESTUS",
	localEdits: CatalogOrigin["localEdits"] = [],
): CatalogOrigin {
	return {
		catalogSlug,
		state,
		localEdits,
		offeredDigest: state === "NO_LONGER_SHIPPED" ? null : `sha256:${catalogSlug}`,
	};
}

export function practiceVersion(
	definition: PracticeDefinition,
	overrides: Partial<PracticeVersion> = {},
): PracticeVersion {
	return {
		id: "101",
		number: 1,
		name: definition.name,
		definition,
		reviewDigest: "sha256:review",
		createdAt: new Date("2025-06-15"),
		createdBy: mockAdmin,
		changed: [],
		reviewChanged: false,
		sourceCommit: null,
		...overrides,
	};
}

interface MockPracticeInput {
	id: string;
	slug: string;
	kind?: string;
	groupSlug?: string | null;
	position?: number;
	definition: PracticeDefinition;
	feedbackMode?: FeedbackModeAssignment;
	catalogOrigin?: CatalogOrigin;
	version?: Partial<PracticeVersion>;
	state?: PracticeState;
}

export function mockPracticeOf({
	id,
	slug,
	kind = "scm.pull_request",
	groupSlug = "review-ready-work",
	position = 0,
	definition,
	feedbackMode = inheritedFeedbackMode(),
	catalogOrigin: origin = OWN_ORIGIN,
	version,
	state = "ACTIVE",
}: MockPracticeInput): Practice {
	const currentVersion = practiceVersion(definition, { id: `${id}01`, ...version });
	return {
		id,
		slug,
		kind,
		state,
		groupSlug,
		position,
		currentVersion,
		etag: `"${id}-${currentVersion.id}"`,
		feedbackMode,
		sendingDecided: state !== "DRAFT",
		catalogOrigin: origin,
		identity: {
			key:
				origin.catalogSlug === null
					? `local/1/${id}`
					: `software-engineering/${origin.catalogSlug}`,
			comparabilityClass: currentVersion.reviewDigest,
		},
		portable: origin.catalogSlug !== null,
		createdAt: new Date("2025-06-01"),
		updatedAt: new Date("2025-06-15"),
	};
}
