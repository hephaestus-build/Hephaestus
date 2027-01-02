import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import { URL } from "node:url";

import type { WorkflowData } from "#src/reviews/workflows/contract/checks.ts";
import { standardMethod } from "#src/reviews/workflows/standard.ts";
import againstTheIssue from "./criteria/against-the-issue.ts";
import changedCode from "./criteria/changed-code.ts";
import channelMessages from "./criteria/channel-messages.ts";
import closedIssue from "./criteria/closed-issue.ts";
import commits from "./criteria/commits.ts";
import decisionRecords from "./criteria/decision-records.ts";
import dependencies from "./criteria/dependencies.ts";
import handover from "./criteria/handover.ts";
import iosScreens from "./criteria/ios-screens.ts";
import issue from "./criteria/issue.ts";
import merge from "./criteria/merge.ts";
import reach from "./criteria/reach.ts";
import reviewComments from "./criteria/review-comments.ts";
import reviewRequests from "./criteria/review-requests.ts";
import tests from "./criteria/tests.ts";
import { ownPractice } from "./own-practice.ts";

const encoder = new TextEncoder();

// WorkflowFiles.digest frames each UTF-8 string by byte length, in Java string order.
export function packageDigest(files: Record<string, string>) {
	const hash = createHash("sha256");
	for (const path of Object.keys(files).toSorted()) {
		const text = files[path];
		if (text === undefined) {
			throw new Error("Missing file contents.");
		}
		for (const value of [path, text]) {
			hash.update(`${encoder.encode(value).byteLength}:`).update(value);
		}
	}
	return hash.digest("hex");
}

/** The Workflows whose questions have a file. A Workflow without a method of its own asks them all of a model. */
const questions = {
	"against-the-issue": againstTheIssue,
	"changed-code": changedCode,
	"channel-messages": channelMessages,
	"closed-issue": closedIssue,
	commits,
	"decision-records": decisionRecords,
	dependencies,
	handover,
	"ios-screens": iosScreens,
	issue,
	merge,
	reach,
	"review-comments": reviewComments,
	"review-requests": reviewRequests,
	tests,
} satisfies Record<string, WorkflowData>;
const ownMethods = new Set(["merge"]);

function asks(workflow: string, data: WorkflowData) {
	const method = ownMethods.has(workflow)
		? readFileSync(new URL(`methods/${workflow}.ts`, import.meta.url), "utf8")
		: standardMethod(data.criteria);
	const files = Object.freeze({ "criteria.json": JSON.stringify(data), "workflow.ts": method });
	return { workflow, data, files, digest: packageDigest(files) };
}

export const asking = Object.entries(questions).map(([workflow, data]) => asks(workflow, data));
/** The package for a practice that an admin wrote, by the kind of work that it reviews. */
export const askingOwn = Object.values(ownPractice).map((data: WorkflowData) => ({
	...asks("own-practice", data),
	item: data.on.item,
}));
