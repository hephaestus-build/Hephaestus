import type {
	ItemEventOption,
	PracticeDefinition,
	PracticeDefinitionOptions,
	PracticeItemTypeOption,
	ReadSourceOption,
	ScanDefinition,
} from "@/api/types.gen";
import { definitionOf } from "@/mocks/fixtures/practice";

import type { WorkOption } from "@/lib/work-options";
import type { PracticeDefinitionValue } from "./PracticeDefinitionForm";

function readSource(
	source: string,
	label: string,
	complete = true,
	citation?: ReadSourceOption["citation"],
): ReadSourceOption {
	return {
		source,
		label,
		needs: complete ? ["REQUIRED", "COMPLETE", "OPTIONAL"] : ["REQUIRED", "OPTIONAL"],
		citation: citation ?? { side: "FORBIDDEN", commit: "FORBIDDEN" },
	};
}

function event(
	name: string,
	label: string,
	recommended: boolean,
	raisedBy = ["GITHUB", "GITLAB"],
): ItemEventOption {
	return { name, label, recommended, connected: true, raisedBy };
}

const repositoryTree = readSource("scm.repository.tree", "Repository files and history", true, {
	side: "FORBIDDEN",
	commit: "OPTIONAL",
});

const pullRequestSources = [
	readSource("scm.pull-request.core", "Pull request details"),
	readSource("scm.pull-request.checks", "CI checks and merge status"),
	readSource("scm.pull-request.diff", "Code changes", true, {
		side: "REQUIRED",
		commit: "OPTIONAL",
	}),
	readSource("scm.pull-request.comments", "Inline review comments"),
	readSource("scm.review-threads", "Review threads and decisions"),
	readSource("scm.general-review-comments", "General review comments"),
	repositoryTree,
	readSource("scm.linked-work-items", "Linked work items", false),
];

const applicabilitySources = [
	readSource("scm.review-threads", "Review threads"),
	readSource("scm.review-decision-bodies", "Review decision bodies"),
	readSource("scm.inline-review-comments", "Inline review comments"),
	readSource("scm.general-review-comments", "General review comments"),
];

export const mockPullRequestItemType = {
	kind: "scm.pull_request",
	label: "Pull request",
	events: [
		event("scm.pull_request.opened", "Opened", true),
		event("scm.pull_request.ready", "Marked ready for review", true),
		event("scm.pull_request.synchronized", "New commits pushed", false),
		event("scm.pull_request.edited", "Description edited", false),
		event("scm.pull_request.merged", "Merged", false),
		event("scm.pull_request.closed", "Closed without merging", false),
	],
	aboutRoles: ["AUTHOR", "ASSIGNEE", "MERGER"],
	readSources: pullRequestSources,
	reviewOnStateDimensions: [
		{
			name: "draftStatus",
			label: "Draft status",
			values: [
				{ value: "DRAFT", label: "Draft" },
				{ value: "NOT_DRAFT", label: "Ready for review" },
			],
		},
	],
	applicabilityClauses: ["CHANGED_PATH", "DIFF_CONTAINS", "HAS_ITEMS", "MERGED"],
	applicabilitySources,
	scanSupported: true,
	feedbackOnWork: true,
	scanItemKinds: ["scm.file"],
} satisfies PracticeItemTypeOption;

export const mockPullRequestReviewItemType = {
	kind: "scm.pull_request_review",
	label: "Pull request review",
	events: [event("scm.pull_request_review.submitted", "Pull request review submitted", true)],
	aboutRoles: ["REVIEWER"],
	readSources: pullRequestSources,
	reviewOnStateDimensions: [],
	applicabilityClauses: ["HAS_ITEMS"],
	applicabilitySources,
	scanSupported: false,
	feedbackOnWork: false,
	scanItemKinds: [],
} satisfies PracticeItemTypeOption;

export const mergeRequestOption = {
	key: "gitlab.merge_request",
	statuses: [],
	provider: "GITLAB",
	kind: mockPullRequestItemType.kind,
	group: "Code",
	name: { one: "merge request", many: "merge requests" },
	part: { one: "file", many: "files" },
	roles: mockPullRequestItemType.aboutRoles,
	events: mockPullRequestItemType.events.map(({ name, label }) => ({
		key: name,
		label,
		versionScheme: "HEAD_COMMIT" as const,
	})),
	peopleRoles: [],
	onWork: [],
} satisfies WorkOption;

export const mockIssueItemType = {
	kind: "scm.issue",
	label: "Issue",
	events: [
		event("scm.issue.opened", "Opened", true),
		event("scm.issue.updated", "Details changed", true),
		event("scm.issue.closed", "Closed", false),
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
	applicabilityClauses: [],
	applicabilitySources: [],
	scanSupported: false,
	feedbackOnWork: false,
	scanItemKinds: [],
} satisfies PracticeItemTypeOption;

export const mockThreadItemType = {
	kind: "chat.thread",
	label: "Conversation",
	events: [event("chat.thread.settled", "Discussion settled", true, ["SLACK"])],
	aboutRoles: ["AUTHOR"],
	readSources: [readSource("slack.conversation.thread", "Slack thread")],
	reviewOnStateDimensions: [],
	applicabilityClauses: [],
	applicabilitySources: [],
	scanSupported: false,
	feedbackOnWork: false,
	scanItemKinds: [],
} satisfies PracticeItemTypeOption;

export const mockDocumentItemType = {
	kind: "docs.document",
	label: "Document",
	events: [
		event("docs.document.published", "Published", true, ["OUTLINE"]),
		event("docs.document.updated", "Content changed", true, ["OUTLINE"]),
		event("docs.document.archived", "Archived", false, ["OUTLINE"]),
	],
	aboutRoles: ["AUTHOR"],
	readSources: [readSource("docs.document.core", "Document under review")],
	reviewOnStateDimensions: [],
	applicabilityClauses: [],
	applicabilitySources: [],
	scanSupported: false,
	feedbackOnWork: false,
	scanItemKinds: [],
} satisfies PracticeItemTypeOption;

export const mockFileItemType = {
	kind: "scm.file",
	label: "File",
	events: [],
	aboutRoles: [],
	readSources: [repositoryTree],
	reviewOnStateDimensions: [],
	applicabilityClauses: [],
	applicabilitySources: [],
	scanSupported: false,
	feedbackOnWork: false,
	scanItemKinds: [],
} satisfies PracticeItemTypeOption;

export const mockDefinitionOptions = {
	itemTypes: [
		mockPullRequestItemType,
		mockPullRequestReviewItemType,
		mockIssueItemType,
		mockThreadItemType,
		mockDocumentItemType,
		mockFileItemType,
	],
} satisfies PracticeDefinitionOptions;

export const mockScan = {
	itemKind: "scm.file",
	include: ["**/*.ts", "**/*.tsx"],
	exclude: ["**/*.gen.ts"],
	context: ["**/*"],
	reads: {
		sources: [{ source: "scm.repository.tree", need: "COMPLETE" }],
	},
} satisfies ScanDefinition;

export function practiceValueOf(
	overrides: Partial<PracticeDefinition> = {},
): PracticeDefinitionValue {
	return {
		slug: "keep-the-change-reviewable",
		kind: "scm.pull_request",
		groupSlug: null,
		definition: definitionOf(overrides),
	};
}
