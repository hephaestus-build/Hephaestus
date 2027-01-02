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

// The reviewed packages of this release. The source digest uses WorkflowFiles framing. The executable digest covers the
// emitted JavaScript.
interface Digests {
	source: string;
	executable: string;
}
export const catalog: ReadonlyMap<string, Digests> = new Map([
	[
		"default",
		{
			source: "726fe21d00cae2212fbe75e2f82f25cd9004615c5e6431727cf67157d2c9c518",
			executable: "1777bdae72ab6bf0c3500473c21adff3a186d38f8b11f308183aa14798675e2e",
		},
	],
	[
		"asks-answerable-questions",
		{
			source: "9d03e1572f771b970f0a671dc8bf049d9ac16badb635c783bf38d3a00bba79b5",
			executable: "47a60f807d256fc3caae4073527234002210c43e3c0272832098e6c0de447750",
		},
	],
	[
		"changes-dependencies-deliberately",
		{
			source: "c805e92532e2273db9fd447086508ef5a9269bf82271e72e34b9f3b7124c28dd",
			executable: "27617fa82d70e89dd39ed40ab8a9ac970ad772b4b789e0185cdd43a30ba91094",
		},
	],
	[
		"closed-issue-outcome-recorded",
		{
			source: "b9e6f1a4936abd9e029f5b47d7614ca13fe6428b392cdd7f0d432a57ddeee765",
			executable: "65cc7cd97d0755b8370a046ef0b0761a14006f0ebd37c55d0b7d30d8365e47e4",
		},
	],
	[
		"commit-subjects-explain-each-change",
		{
			source: "0748641d1fa30e95bdf0f15360d29ff7cb4c5a7eb5c4e8baf7f42dbc5f98fd56",
			executable: "ace161ed4983dfd215850cb637fef61208eb450532c2cab7424e4c57a18f50d4",
		},
	],
	[
		"commits-are-atomic-and-cohesive",
		{
			source: "0b371d4f33c0f5d222afbfa235c8ff267eaa60d82ce3f407183e7ac82057a0e4",
			executable: "e01d57cf5e029672cd53c4ed00ab45c5518c0d6c6f9a45aff8f815b1b0fc9d87",
		},
	],
	[
		"defers-review-asks-into-tracked-work",
		{
			source: "9387763109032fca232b2e5bce04d6b9fb68d017b855756cc0e31a536293fc64",
			executable: "a0e7601f2536e058e14140c5c563cf0c8da98c406228dbc4716cd7521c402ac2",
		},
	],
	[
		"engaging-with-inline-review-comments",
		{
			source: "a1ace7169cc5128cc7281cfb314079b97772143fb83d772fb5ccdf9971093777",
			executable: "c3b9af1650e5a048c84b2e133da60ee5852809fb30e78a9a7b930999b546e811",
		},
	],
	[
		"links-the-change-to-its-issue",
		{
			source: "781580e93a4761bea994d11448d51a57f96fecc5395ba8f5975fbdfd84ad1e12",
			executable: "8b530447371a15e7c46821439881e4b13fa115b5df0e0183c4951dc3e141899a",
		},
	],
	[
		"merged-past-unresolved-review-threads",
		{
			source: "008e159c09781ae8d9e120790a22149b958a3f7cda58c1a199e53429639a85e4",
			executable: "2fce3cfb5d29fef972ec15197ee9d9bd8671da1dae2cae6c41ea4b364d0902a0",
		},
	],
	[
		"merges-only-after-approval",
		{
			source: "1b2b9655517019087e81a231ce38acbcdc6e0b44678c47a25199d7a89e138c04",
			executable: "884de6b7b965274c6f318524641db4c0ac6d18b63d69a7f235743b6f30ddb96a",
		},
	],
	[
		"plans-the-work-in-an-issue-first",
		{
			source: "657077ed0333c6aae88d0142ffc16ba4edf539c5cf58dfb97e9d1e08ee310c78",
			executable: "4875ee4633d1850b2a5f368e7e218796f607bd4de6b946aa22f464509b48056f",
		},
	],
	[
		"published-decisions-name-the-alternatives",
		{
			source: "05f84fd02b8d55c49ebfa5f32ab589d87ef2d8f22568a94eb9cf8608281c5ea2",
			executable: "e093a78fd5d91b4e949d5bbae1925748930abf4385b8a449b2c60d44ffd27bed",
		},
	],
	[
		"ships-a-preview-with-each-new-view",
		{
			source: "8d78e72ee7a37dcb940cbf6105d5c6da369c3c9ee6614a80d54d1bea6cd14524",
			executable: "d5562c27ae9ceb7401975936056acf6ab26cd822d432c792f9cc23d18e9015c6",
		},
	],
	[
		"validates-and-escapes-untrusted-input",
		{
			source: "fdbcb4bceea04ad4e0e5a5714e20b9b572bd393a333a7b90a688ddb0b9ec8c19",
			executable: "1cd4a597ea0dec3149e23c88b231e2b908867519243aacc47655216dfff98015",
		},
	],
]);

export function verifySource(workflow: string, files: Record<string, string>) {
	const digest = packageDigest(files);
	if (digest !== catalog.get(workflow)?.source) {
		throw new Error(`The reviewed source for ${workflow} changed.`);
	}
	return digest;
}

export const shipped = new Map(
	[...catalog.keys()].map((workflow) => {
		const file = new URL(`workflows/${workflow}.ts`, import.meta.url);
		const files = Object.freeze({ "workflow.ts": readFileSync(file, "utf8") });
		const digest = verifySource(workflow, files);
		return [workflow, { workflow, files, digest }] as const;
	}),
);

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
