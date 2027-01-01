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
			source: "c426c51115e5f4e45d1e1c72951c0644abf0875d282862bd0598a1dc2e70ea1b",
			executable: "a49c4cfb5b6feb3abec4cf6b655ae8195e5d8444954a8d91f14c5883c1cb6296",
		},
	],
	[
		"asks-answerable-questions",
		{
			source: "f892708ecb0b05aecf089b687c7f802a5d678c02993666c562b95ea7acf264a2",
			executable: "af32b33d6b398bf4f0417b8b0aa867dbe8fbeab568e8404f979a9fa644ccf39f",
		},
	],
	[
		"changes-dependencies-deliberately",
		{
			source: "4763a04c77773d18b3ac06640581c03b835cfd0dd87895e349239961169c1522",
			executable: "816b187f7b7f6790d1a15d07240155bd2c06d952858a7ba7637e509fea4b576d",
		},
	],
	[
		"closed-issue-outcome-recorded",
		{
			source: "6b2334624c4f0debce9d29dd90825442a7c647e634fdd99bf062b11589236c4a",
			executable: "91955d2185cd2ad9fad9e2edf23d070bd437141b558a7c64766d9b81368a3cf9",
		},
	],
	[
		"commit-subjects-explain-each-change",
		{
			source: "e933239652483d387f2355b623594e844b69f88b0471aa41ab7e02220eda56c6",
			executable: "7a72632b74d704348a1d21b435a00b19b5c6d99df36f5fe7bdb79ead508b0251",
		},
	],
	[
		"commits-are-atomic-and-cohesive",
		{
			source: "bef37090c5ec662a8ba3d5ed64728c61fa456b1d079dea606cd491b0361af7c3",
			executable: "c2644d51f5525f8ced5802f9d71463ef4b06a77a382f5c3654255c759eb08cf4",
		},
	],
	[
		"defers-review-asks-into-tracked-work",
		{
			source: "4c838e2cf1312566c6b6928284cb3da8c366943c3844dba0a23178eb5ef02ac2",
			executable: "ecbb108c8364c9e397beca3c656e8ad72170be3f819abedadc3ad1f5e987dec2",
		},
	],
	[
		"engaging-with-inline-review-comments",
		{
			source: "f1b44458a56f6ee8114d621278edc24a35f886a8a0a93089c172572a86a658a7",
			executable: "2d888b99341dffbcb5002820bcfcb9a26819a4378afb926c6cc6def2ebdf46ed",
		},
	],
	[
		"links-the-change-to-its-issue",
		{
			source: "1e75579d12893ea31e9e060761f0ebdf1476e46a33d4620bf386132dbcb7144d",
			executable: "cd20dda50523130c4679e39c381d10da65b625988da92e9571f1f7ea7c738a9c",
		},
	],
	[
		"merged-past-unresolved-review-threads",
		{
			source: "59535810ca3809b884c91213c6e6c0edcfbca0058dbeb658d7bc0edb9a48d304",
			executable: "dccafac8a9a7a86d40a2efb975514c9b60ebd42130772d163a320ca88ea9225b",
		},
	],
	[
		"merges-only-after-approval",
		{
			source: "72c6163b0a62e438d47d9dd6c25925016078278c26374f433670ff21c5a1d09e",
			executable: "9cc48093c34296dfdd006f00b357e9b6d423a279bcaf10e8350715599dc24592",
		},
	],
	[
		"plans-the-work-in-an-issue-first",
		{
			source: "0b623be75de31e72f7c0d9103155c2bff9c6344e2573af9882546eed56330911",
			executable: "f8075257f4c715232933ec5ae2789b1f0b8cef1f8d89dff9af540279aeea2572",
		},
	],
	[
		"published-decisions-name-the-alternatives",
		{
			source: "bc5090d4be25fa0102e37d6a9db4b9438f7d8ecaeb5aeaf39cb0e6386b5f28a9",
			executable: "25ebc8e2653d91687f6cbda8a7f82bd3f5bb749410acd6db303b170cb5683b37",
		},
	],
	[
		"ships-a-preview-with-each-new-view",
		{
			source: "0b2830267958caca65b11970af5491bad65a66cb4ed0fca667f13f46d6192f75",
			executable: "ae0efa95cea27a341605cf8c32028a813c7b8c32a7d5667d5fa88d483cb19868",
		},
	],
	[
		"validates-and-escapes-untrusted-input",
		{
			source: "7f5651a768c00d0e11a2f993a29263ff42c63594a80de930c999e826039a2d18",
			executable: "fd3cdf8d37e59e36f4664b3416d522fe41cf68030be8af2b4f4a1127aa07407d",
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
