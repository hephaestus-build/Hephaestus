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
			source: "eb05ecfe7f8c4ba610a839de976346eeebd07ae7ab311ed837d4785e2ede4357",
			executable: "f12e6a9661f0b387a5b8bc8044b03f2797a7b514063b87e8fc6b1747b3ce851a",
		},
	],
	[
		"asks-answerable-questions",
		{
			source: "f7785e67517a2ffcc79465e92351f7358781b0ae8bec04523949e38d0c2fd20f",
			executable: "71f58f8834857c17362dbcb6649151fcce14fa2f77fc2d2790a90156e4ac49cc",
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
			source: "3fe76615abe952c12aa41b4f1497784ca5ec051fb3ac7a8f9dc9eb37e4db78ab",
			executable: "1aa64aee89f9dc91264f1e66b5b697c52466316922aeaac13b3c4d9358a49f59",
		},
	],
	[
		"commits-are-atomic-and-cohesive",
		{
			source: "b0694d086232c05e71eb891d17bceb7ce2fb6e6be7fba6440f0dadb9d34c9274",
			executable: "4d04df1db4bfe2f57a81ce8542a92c9f15b6661f460710fb3e8f405bb0d2f9fc",
		},
	],
	[
		"defers-review-asks-into-tracked-work",
		{
			source: "0675294ae5b6c487f3f93f3d145cb3a7eb147159dc457d54751c46d0797d3b98",
			executable: "40edb4929861c712b34a631f2960e2b50633a136de3cc5fbec3ffa02a57ae5b6",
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
			source: "e979b1a2972a7f75358c1ea572e16e95d19422cfcafee6744f3c69d8ccd6ab18",
			executable: "62eaac85250b4f6462f69d8e22f1957b9270ca8c68184873b09ae5629ed9b2f3",
		},
	],
	[
		"merged-past-unresolved-review-threads",
		{
			source: "46cf3f83ac1fa5ccea236a1fc14f89354b7a67b7b90c6b2bdc10a21537aba8c4",
			executable: "c57e3eb805299862ac4f2bbc4329f27d49813f80324194f4dfb5b91ec3d44204",
		},
	],
	[
		"merges-only-after-approval",
		{
			source: "16f9f690c0f02c862aa153c71023fcd3d599254eaf279fa5505c3521c033bd7b",
			executable: "7f8758691742756ef3ad1a5d0bb534e8e3163339b864c52af572134e890a0293",
		},
	],
	[
		"plans-the-work-in-an-issue-first",
		{
			source: "89d16f1f236edf643bc333e8647556170fef552c113dd1ce886fd8776613f1b2",
			executable: "fa7b8dd6c88a77eafec1f4aef1b798d3c9eb9eb23cec89c340a84316788a7232",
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
