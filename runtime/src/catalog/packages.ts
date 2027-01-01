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
			source: "38cc4c6a2b88f807eb2760e1693338e75030ed5b6668b0ba06812ba212879d4b",
			executable: "356e8a4ca961dffd1e67655957a4941311934c791cc975b4bc192b6e6b49fb44",
		},
	],
	[
		"asks-answerable-questions",
		{
			source: "d4c6d137a69d2dba618bf639ad18804324973973d375e9a3ba175f54288aa061",
			executable: "663bcbabd995b57ad5e99e5dd8a6ea67fb1734914f210a82fb457b05934d041f",
		},
	],
	[
		"changes-dependencies-deliberately",
		{
			source: "13051c291b1076f414d21bc51ce861740138d3d41b0a46305fbae4a6f481937c",
			executable: "f662965567a38f516009343e2d2bb3b9da2180664d9ef828a4fba82712119a03",
		},
	],
	[
		"closed-issue-outcome-recorded",
		{
			source: "647a7cfbfcdf2931800702d30865a8c885897fd8efa9d1252d9ed9ba3d1da698",
			executable: "470f792e7689d1184b136c62b322afdb656c1e9c04033e04defafad0d494da0f",
		},
	],
	[
		"commit-subjects-explain-each-change",
		{
			source: "f604b9d2bf47f41acab79bd5fa84882b3e698ad0eea44abb33a1e9e3fe3fb321",
			executable: "a52f4a0caba9f4f4bc572a0be6bc44b71228945b146829c366d0dde46633c92f",
		},
	],
	[
		"commits-are-atomic-and-cohesive",
		{
			source: "ccc1ddc32cad27a76b3d3690b572a07cacfd722d4143656546e2746ed1bf7090",
			executable: "ceef9b849a61bd6abd9d014fc1eac411c589661e607c76f9c6df7d00856ac7e5",
		},
	],
	[
		"defers-review-asks-into-tracked-work",
		{
			source: "7b8d16c866f94df204ea3e56a0b0ff494277ed4aa8da0879efa9526fa7e8a696",
			executable: "832767811c740e66b16991fc11c6f47cd5d53aed998420de1016ee96790466f8",
		},
	],
	[
		"engaging-with-inline-review-comments",
		{
			source: "eea439191bcafebd6817ecab17b77df3dc55c2274e34ef90e52f23eaffb3045a",
			executable: "50f4a82095a9f763f8e2665f83aee3e2b76fd745e1c173445c2559aaf713807c",
		},
	],
	[
		"links-the-change-to-its-issue",
		{
			source: "359c41dbbd059ed1763593c5972bc6292e101948ef18fc17064a76608aaee8d7",
			executable: "71de6973753b7279c11c9f2e0e6ddc046a6fe3a03123196dbda482b5125f8d5a",
		},
	],
	[
		"merged-past-unresolved-review-threads",
		{
			source: "f9d594786770da40746e348d43aa6405f791b1c113b64cb9c2df963799dfe930",
			executable: "e80c88a66353f5ca9840987b51116b2d728efea3dd6051d3dd667e60a45f8659",
		},
	],
	[
		"merges-only-after-approval",
		{
			source: "d58d7dfb55af3092e7b5fb16e0363165591542c0add84e8639cfbe99224ba423",
			executable: "d2551ca2f6dcbf1575ba2e7bdc65b9cad3e39b38b84748b490575abb78d85f7b",
		},
	],
	[
		"plans-the-work-in-an-issue-first",
		{
			source: "275b5b6235b452e454409bafd761f1f9118040c4514dbcfdd23adcd061688097",
			executable: "c6ba5abc03107fa078ee23cae80b1e4005027c82ede6628c7c9b13c8b18b85a1",
		},
	],
	[
		"published-decisions-name-the-alternatives",
		{
			source: "72221a0baa7ad276182742d8caab95bf3cb22784fc1a71cebd278200cadad0a5",
			executable: "077291a06bdd6bfa847b17abc45f294267ae8367a59f00ae6504e682e4379a9a",
		},
	],
	[
		"ships-a-preview-with-each-new-view",
		{
			source: "f02396fbad68669767c1833e232981b842058bb5a9ddd324204794dce68667a9",
			executable: "6c631e22263c8d980b5b3f0c6f065ce5bcc1b9d107f0ce0dd1aac296d2a50cdf",
		},
	],
	[
		"validates-and-escapes-untrusted-input",
		{
			source: "cab40eff508cd2cf3e259a9914b7afb9cf1202de367c0960462113cc1bdb4ca9",
			executable: "f1df551be74bbbc7a3cc94386f00f16e8b97a4065d285010e63e448868a1b4db",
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
