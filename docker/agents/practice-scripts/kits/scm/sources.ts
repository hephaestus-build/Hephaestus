import type { Source } from "../../lib/workflow.ts";

export const DIFF_SOURCE = "scm.pull-request.diff";
export const TREE_SOURCE = "scm.repository.tree";

export const FIRST_SOURCES: readonly Source[] = [
	DIFF_SOURCE,
	"scm.pull-request.core",
	"scm.linked-work-items",
	"scm.review-threads",
	"scm.pull-request.comments",
	"scm.general-review-comments",
	"scm.pull-request.checks",
	TREE_SOURCE,
	"scm.issue.core",
	"scm.issue.comments",
];
