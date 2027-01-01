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
			source: "f3181f1771209eb42776f6a2bc4859a4641811eae8f1eb62bce7f7e516eea2f2",
			executable: "bbc62860a612f681953fbb50436d680eff9dda5105a2ae3e21e46ac5aad97517",
		},
	],
	[
		"asks-answerable-questions",
		{
			source: "a89c0e33572c6f2671b5c67cfef9208d7fd297d2ddd366f4b581f9925d463b22",
			executable: "f65fd16855e470edb790109941960b3514af9b43665d044c74383b1840aa6617",
		},
	],
	[
		"changes-dependencies-deliberately",
		{
			source: "75da718d981a8f15210daf43134e373833d9ae1327748f67b9350b277668a70f",
			executable: "30d6facd535323f23c475b01939787a38741032d34fb76acdf00cc72d3c07945",
		},
	],
	[
		"closed-issue-outcome-recorded",
		{
			source: "a084e8fd313faed2277924f7cc10fa2c222257325a4557c948086b1bf0178891",
			executable: "d7c47a3554f11eb6e2ea151a6ec8cedbb2fa6d000b82e31f996b7b9850ed9881",
		},
	],
	[
		"commit-subjects-explain-each-change",
		{
			source: "08530a51960be44d80d4364d1882485e8930616315050425fcaff6e481542aac",
			executable: "753770c7676345055f28bf0ef8c7831440dfb31e8d3e804784f961bcd88ead4f",
		},
	],
	[
		"commits-are-atomic-and-cohesive",
		{
			source: "04b32eda4771097ba9a6360f023cab6cc716bf2fc1e163a4b24f33a4520d8074",
			executable: "21d8d7ad4b0bd9448c71cf08fbf3e3276419428b769e83a4b3836ba13ec8b29d",
		},
	],
	[
		"defers-review-asks-into-tracked-work",
		{
			source: "e5a49e9477c266ecd33a940dbe668c0b826a6dd3e9965897c98f7deacea13cfd",
			executable: "64536781abf6faa27d60701cc7f4b9d24b047260312dbe5563fd8a50538d6def",
		},
	],
	[
		"engaging-with-inline-review-comments",
		{
			source: "999d0458cf4de3da91563e91d2a3f904d7d947f7b18bbb5eb5b5fa39dce4854d",
			executable: "25c3180664ff191d59e9c50c66554639fecdfa8a3ce9c3747eec3779ff95258d",
		},
	],
	[
		"links-the-change-to-its-issue",
		{
			source: "483a2bf6088c3bec94ce82bc5574a0cc9e9f1b37591b3711ab699d08a594aa9f",
			executable: "60df1a93b14e0a37e49fccc08066e050536b6bfc41743cbb7f72191fd7dd7375",
		},
	],
	[
		"merged-past-unresolved-review-threads",
		{
			source: "df7c4351dab1da3689857ce5c87c23941e7d4c606d703cf90cf94fd4a83b8911",
			executable: "15f15a2dcad99463505cdcb813d60273572cd39733a781f770eefb6e2fe805a1",
		},
	],
	[
		"merges-only-after-approval",
		{
			source: "f3e2c42bc6fefce6a77d74bf02b0a329442e69ea060c7ba8f8f3c3167f8212c8",
			executable: "efef24c61be35b12b994d9e8c89c750e2402c4ecf4c2be184f088d6c1dbfe05d",
		},
	],
	[
		"plans-the-work-in-an-issue-first",
		{
			source: "f0080eaaafa49764f582675d35e8dd4a5657631abfa3fd9d6498f61292924daf",
			executable: "6fb618fcef06f4b683c4be547c4c9000bb9b9a9494d62b6686b0a9c7d0a6e85a",
		},
	],
	[
		"published-decisions-name-the-alternatives",
		{
			source: "9d10b8b67f060be55f7a31168e1689813d4052dc74f5687080d9f68928118f6e",
			executable: "bda8de75ed5e4c933bc0e67362bc5d40a43c61e35c26d680b74e93f234696b51",
		},
	],
	[
		"ships-a-preview-with-each-new-view",
		{
			source: "d6780598ed00d26a51b748fe50aeb5b338a3fc221dba5079fd4be98b1ec75af0",
			executable: "3b734c314ffdd6cb334744275b6907146e53d285a0a38f694a97b5b2172f06da",
		},
	],
	[
		"validates-and-escapes-untrusted-input",
		{
			source: "3c727f81469989311ebf6b95afe73570b6fab0957822ec203bee0c34837215ed",
			executable: "3b2ff9c1f69669b08460e3d39046d8d3e7683ddc5ab141cda0c7c62c06ea8b75",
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
