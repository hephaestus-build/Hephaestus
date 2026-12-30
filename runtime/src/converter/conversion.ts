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

// These are the inputs and outputs of the one-time conversion. Later revisions go through adoption.
// The original and source digests use WorkflowFiles framing. The executable digest covers the emitted JavaScript.
interface Digests {
	original: string;
	source: string;
	executable: string;
}
export const catalog: ReadonlyMap<string, Digests> = new Map([
	[
		"default",
		{
			original: "75d7d0f9fadb1fcb8e98f05f12d4528cfe132d199c18a136e2a4d6fe839e9535",
			source: "cb8e5bf19ba0d492e04ddd113bf3166ebe707991827735ce3cad5d865863dfe8",
			executable: "f257a51bcf4ff4ed80911f878b8d5b34b8dc138b3c4bb918a084d2abcac9b793",
		},
	],
	[
		"asks-answerable-questions",
		{
			original: "185a5e733b31613f4d00d7eb3ac1d39191c1a364e4f57bd901c832f45b0fff81",
			source: "c6ca5abe35365aab2809bc70b5c5d3e9df13a6d19c10588a2fd026ba1f01dd92",
			executable: "64e612804535d5c547c8417136f606ac1eafef667cf248394f4fb64078e5e050",
		},
	],
	[
		"changes-dependencies-deliberately",
		{
			original: "6031d3295dbcf068998230d09a8c0bb36d77b56ba0ccf044cc023eea9d5b85c3",
			source: "2797867084164d8434f795935eb0e29af46f75ae7c1894fc5de4d4521aff6a38",
			executable: "c2d945d4983a6518de1975362c6fc695413a88edcd5c34abd7bc6286b6c53692",
		},
	],
	[
		"closed-issue-outcome-recorded",
		{
			original: "b424bacaeb0eab06692e793e6c85dd69fc3356da8bdba40c99ce73ee67457a7b",
			source: "f6c5367b3c16e3e987d3a3fb080cfbafcd76c4fba1e0acb71d274b0d06aac19b",
			executable: "792e067d0dbc3ff52b65f63e8490f93ac1da3d41649865d60167ed5547edb4c1",
		},
	],
	[
		"commit-subjects-explain-each-change",
		{
			original: "2c03013fd4c4585cae592a33b1643a1793f78a9d276610a9c0179d9b959bf6c3",
			source: "69be04098bce20623422bd6a2e69609b97e48ca3ccea019a5afce5e5819cf19a",
			executable: "7b9be4071a30aece11afa4e26f2758096f1a5d38cfb16afc002a816fc63f0195",
		},
	],
	[
		"commits-are-atomic-and-cohesive",
		{
			original: "848b2a1fd61b2dce7b973d2e6ac74467dbd351d11fef9a7ccd44e580265d9ccf",
			source: "ca6229a1fcd16a069cd6b3e76fb9adb699ad5dedda02951c24915da5b514e1f9",
			executable: "882a6131d6267d1cb02ec909ec7d1e05205b5faff6a7e3e0cbc4bda5512e6111",
		},
	],
	[
		"defers-review-asks-into-tracked-work",
		{
			original: "caa58a2a3be0880b7044182c7672db3bf723e683e080390d1bf9d16d5716dca0",
			source: "bb5b6f50574c016b21f3239b889e0f4412038ff0f0983b7bba214aa5ebf42573",
			executable: "a1e1f25b1725147a27835d7864dc2d15a0685d45221f831f1334eafe37515d04",
		},
	],
	[
		"engaging-with-inline-review-comments",
		{
			original: "bdd2bfa55bcd031fb10c9468a68f132f7370c973e7cb41afe6106bdf49589f8e",
			source: "e9f4e57879394a023b388c837fab87262431a04059abac785bdffb0691340c9f",
			executable: "97e681e1a910e634409a001086f9fe96169c9c19347315330fb2df7f461896c6",
		},
	],
	[
		"links-the-change-to-its-issue",
		{
			original: "f1a7118a54fc6f3207ca5503e2514c7dd13e6c010f3a121cf8f2826503aa0b9c",
			source: "34e8dbe6eeb1b604bf9adc3c8b5564fe7d414982467e76fbbc71699220d453a3",
			executable: "3c67e8b660d115b8afe43cd953d65346ddd173af909ed5ac2aac5a87be1458bb",
		},
	],
	[
		"merged-past-unresolved-review-threads",
		{
			original: "22ab975bb83d1426a7f6a9404a8c0886de274f0d3eafd9e8da391dc49fc5a558",
			source: "666461192e88bfe5438148f356445044bf2e433ae674ec1e1466ce4174260312",
			executable: "641681061db2ab7602da94b8812344b5532dcd8746592ad5ac2f6c065a150011",
		},
	],
	[
		"merges-only-after-approval",
		{
			original: "da2ff868ddeb49b614b6b077e1fd1c080a40c5251870d30dc21e40ffcd392131",
			source: "627b9ae67a7c18575120e0339b3b997684442f786d52d68c60d4aebe89acd46c",
			executable: "74be72522669e81bfec27516236424abce1fbbfa09ca83b6b34e47aa43ab7688",
		},
	],
	[
		"plans-the-work-in-an-issue-first",
		{
			original: "cf8dbdd220ba85dc6726e5141d875446308c4decb0159fc8ce4fa21f77626086",
			source: "f6db92d835412bcc1940c8de5d3d68a9b81871d316b94b4d5f30e344e6f5d74e",
			executable: "e1c5eeadde99a865a2060fccf64389bc675409755f02cb844e6a06b111e6f0df",
		},
	],
	[
		"published-decisions-name-the-alternatives",
		{
			original: "65fdf3bb916858674a0f2efdae1da7e137707dd99b9ce248867b98c6550911b1",
			source: "fb3d39e9985f8f86dbd507e31588a29c4e1312740a15c8355be26bd6663430a9",
			executable: "d590c0379cb2d3fca3d457d32921238edf17b89e15ae88b3e09bc183e77949b4",
		},
	],
	[
		"ships-a-preview-with-each-new-view",
		{
			original: "b9737d5ddb2818d22884951e7caad7448c5e7db6589699069b1ecb1f18cc45f3",
			source: "10997fb292df98f4a14c110728f4910bc481fec8d91cf32035fcb102a991137f",
			executable: "66e511e607c77189817a454a2b8df0361e166209656f30d2c98affc53f5feab2",
		},
	],
	[
		"validates-and-escapes-untrusted-input",
		{
			original: "42c78af24c77477c6d54ca7e6492e14e2c6ed95a069fb8850895d7b10bb85476",
			source: "ba5a78c0cc52fa9cf878112558ec64a27fe36b52efd58745b5523d18a1fa8ee7",
			executable: "2e03ad52544ee2364ed95975f695c20b2b5378b1f6b3d1d5c21031086f35e795",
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

interface Original {
	workspace: string;
	key: string;
	version: number;
	id: string;
	digest: string;
	files: unknown;
}
type Reason = "UNREADABLE" | "TOO_LARGE" | "DIGEST_MISMATCH" | "NO_EQUIVALENT";
export function convert(original: Original) {
	const { files } = original;
	const refuse = (reason: Reason) => ({ state: "readOnly", original, reason }) as const;
	if (
		files === null ||
		typeof files !== "object" ||
		Array.isArray(files) ||
		!("workflow.ts" in files)
	) {
		return refuse("UNREADABLE");
	}
	const entries = Object.entries<unknown>(files);
	if (entries.length > 64) {
		return refuse("TOO_LARGE");
	}
	let bytes = 0;
	const sources: [string, string][] = [];
	for (const [path, text] of entries) {
		if (
			typeof text !== "string" ||
			!text.isWellFormed() ||
			!path.isWellFormed() ||
			(path === "workflow.ts" && !text.trim())
		) {
			return refuse("UNREADABLE");
		}
		bytes += encoder.encode(text).byteLength;
		if (bytes > 768 * 1024) {
			return refuse("TOO_LARGE");
		}
		sources.push([path, text]);
	}
	if (packageDigest(Object.fromEntries(sources)) !== original.digest) {
		return refuse("DIGEST_MISMATCH");
	}
	const match = [...catalog].find(([, digests]) => digests.original === original.digest);
	if (!match) {
		return refuse("NO_EQUIVALENT");
	}
	const next = shipped.get(match[0]);
	if (!next) {
		return refuse("NO_EQUIVALENT");
	}
	return { state: "converted", original, ...next } as const;
}

interface Pin {
	workspace: string;
	state: "ACTIVE" | "DRAFT" | "STOPPED";
	workflow: string | null;
}
interface Head {
	key: string;
	active?: string;
	draft?: string;
}

// Selections name original IDs. Resolve these through the inserted successors in the same transaction.
export function select(
	workspace: string,
	versions: readonly ReturnType<typeof convert>[],
	pins: readonly Pin[],
) {
	const byId = new Map(versions.map((row) => [row.original.id, row]));
	if (
		byId.size !== versions.length ||
		versions.some((row) => row.original.workspace !== workspace)
	) {
		throw new Error("Invalid workflow inventory.");
	}
	const standard = versions.find(
		(row) =>
			row.state === "converted" && row.original.key === "default" && row.workflow === "default",
	);
	const heads = new Map<string, Head>();
	for (const pin of pins) {
		if (pin.workspace !== workspace) {
			throw new Error("The pin belongs to another workspace.");
		}
		const row = pin.workflow === null ? standard : byId.get(pin.workflow);
		if (!row && pin.workflow !== null) {
			throw new Error("The workflow pin does not belong to this inventory.");
		}
		const key = row?.original.key ?? "default";
		const head: Head = heads.get(key) ?? { key };
		const field = pin.state === "DRAFT" ? "draft" : "active";
		let value = "DEFAULT";
		if (row) {
			value = row.state === "converted" ? row.original.id : "READ_ONLY";
		}
		head[field] = head[field] !== undefined && head[field] !== value ? "CONFLICT" : value;
		heads.set(key, head);
	}
	return [...heads.values()];
}
