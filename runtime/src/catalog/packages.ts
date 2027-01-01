import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import { URL } from "node:url";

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
			source: "7356b25d496fb3b3c36b09ec33be8936596d6f198e75710130f5876cd4e62e88",
			executable: "76301f0e2064300c86793b6573f6f13dfd3c6dfae9032dc6fb279fa46c8ba09c",
		},
	],
	[
		"asks-answerable-questions",
		{
			source: "044fa540314dda9ac6b7cb306e5f4e711e197a6c5bbda4f01f515eb517b7cb54",
			executable: "b84c8c189a0bf3bd7c71c90c2de76d0985cf3012ff1251452a02606e6d84ec81",
		},
	],
	[
		"changes-dependencies-deliberately",
		{
			source: "9478f01847b59fd1d6e4158586a7b0f3b7f85e0c2287af1568fc914d6644c2e0",
			executable: "2e616fa9f9cc9104620e65a381920fedce1639b24e3464793b67b8d79df00b9f",
		},
	],
	[
		"closed-issue-outcome-recorded",
		{
			source: "bcb649bfb74494c59b9a981a39fca0442cee28689bcfdcbb3234aa8d414b4376",
			executable: "3ea8a807dbfb4227f98b53d4c53c1ec53a8c76ab702a78febb8555d21984490a",
		},
	],
	[
		"commit-subjects-explain-each-change",
		{
			source: "56890e7933e101f55f7bf9c7b5e6db55b10dc640d70606181cb12c8d0733fc0a",
			executable: "ff454f9094fbfa90633d958469666494506948d923b578d01d63e56094565b5c",
		},
	],
	[
		"commits-are-atomic-and-cohesive",
		{
			source: "0ccb03c0f11f42ee1fd2857a78c8ce0f29baf95afd3f3a8dea87d0bf10e5eff7",
			executable: "87c9d6f6d66d16caf2146f415e30dfb5b1058dbe27244c0335281f92d02c20ee",
		},
	],
	[
		"defers-review-asks-into-tracked-work",
		{
			source: "42b9c7b09243d182239c5b4153293863a9790e001e63189d9b3f6bc1209ebc15",
			executable: "3ae55f222a62a3e1dbf847778fbafa402c7836606457dec93031eaf640a1b842",
		},
	],
	[
		"engaging-with-inline-review-comments",
		{
			source: "50ea805e608a89a5f5a1cb9452579553b3719287b206230d6dfda2323aab0047",
			executable: "bfd3bcadd6b3320c2741d21852eb729a7fbe3c8363d79c5bf7b6e93bd0b8b7a9",
		},
	],
	[
		"links-the-change-to-its-issue",
		{
			source: "7d1abe731cc012afb99dc2e8a5bab3d179e60aef4a8423ef08d3c26731fda392",
			executable: "49df8ce9f16cd01d373d6e1cf27341752be51abc165c10b5a3741a50e4851733",
		},
	],
	[
		"merged-past-unresolved-review-threads",
		{
			source: "52e6cf484ca46dc167b4e969bf3ab022c348510337256f947dbbeb597ba1c635",
			executable: "ccae208e6480d56323f938d61a47fe9954166facbd154ce91e836e90805a1073",
		},
	],
	[
		"merges-only-after-approval",
		{
			source: "9392bb574447770920516ba90986dd0fbc1e56cd39bc0bded4cc238a01cc8bda",
			executable: "39c5dc8dc0c87b3baa3b4f91fa9264c8dfaa0078a876a29a52fd79fe3e5f5f20",
		},
	],
	[
		"plans-the-work-in-an-issue-first",
		{
			source: "3dfbef0d92172c07f8fe472099201912144162d75f4743ff16cddeaca127c0ca",
			executable: "117f01943d71e948eae3aaa394d4a262a4496d9b53bdb63a7ee2d432a321654e",
		},
	],
	[
		"published-decisions-name-the-alternatives",
		{
			source: "d03d475fe1bcee54e3770dfc244b05332c20dbc54b997139ce7e3755096f26cc",
			executable: "44573e2ea14d142a2e9cc3e4a6923c73afef2dc7647c080b9db5216f34251a60",
		},
	],
	[
		"ships-a-preview-with-each-new-view",
		{
			source: "1d52400e2fecf324d15b3dd76c108c1782f0e77bd45aae5b18235d23830a9a71",
			executable: "b80e4d0248bee52236b8db6bcdf45c68494afc8e1b65586188a0417e4c526cd7",
		},
	],
	[
		"validates-and-escapes-untrusted-input",
		{
			source: "218f716c85f8e09c327754815af9ee5229f9637663f38bcf60f1017d2f12dc69",
			executable: "9632a789b1b54f9f75a273a0d63151717a8853a75aa233c6fafde319d6ebd1e4",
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
