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
			source: "8c0edba10f59446c24b8259825f087add780265d16db71926dca9ebe8bbe06ef",
			executable: "d63c0f4911d78da3e3c6a8511f6f97d6c6aaa12d3bb44c8cef4d0e78eb459003",
		},
	],
	[
		"asks-answerable-questions",
		{
			original: "185a5e733b31613f4d00d7eb3ac1d39191c1a364e4f57bd901c832f45b0fff81",
			source: "4daa0d5bc5bc2f500d6914686bf422bedb19a30389a790689e602aa355c829b4",
			executable: "0b0bde2c817ebefb4d870af71670192ea981c46fcbdad26f0cd37d2892dd8d7b",
		},
	],
	[
		"changes-dependencies-deliberately",
		{
			original: "6031d3295dbcf068998230d09a8c0bb36d77b56ba0ccf044cc023eea9d5b85c3",
			source: "75da718d981a8f15210daf43134e373833d9ae1327748f67b9350b277668a70f",
			executable: "30d6facd535323f23c475b01939787a38741032d34fb76acdf00cc72d3c07945",
		},
	],
	[
		"closed-issue-outcome-recorded",
		{
			original: "b424bacaeb0eab06692e793e6c85dd69fc3356da8bdba40c99ce73ee67457a7b",
			source: "92f2677fe8497147e4e5304ea7ec28aef6a1e23e9c6e40dc9c4c4a8a9c29aa99",
			executable: "716a3a4365ad3dfdeb73ac399db7a256c874e902c1bdc91d8a2a35a925269aa2",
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
			source: "ff54e86ddeff129473f8929a5640d04c08d126edf988fe2e795c7719906e282a",
			executable: "514d133b9843d17fe5e48649e67ca63a462e3386303bc0597b87f6a5661f63aa",
		},
	],
	[
		"defers-review-asks-into-tracked-work",
		{
			original: "caa58a2a3be0880b7044182c7672db3bf723e683e080390d1bf9d16d5716dca0",
			source: "e5a49e9477c266ecd33a940dbe668c0b826a6dd3e9965897c98f7deacea13cfd",
			executable: "64536781abf6faa27d60701cc7f4b9d24b047260312dbe5563fd8a50538d6def",
		},
	],
	[
		"engaging-with-inline-review-comments",
		{
			original: "bdd2bfa55bcd031fb10c9468a68f132f7370c973e7cb41afe6106bdf49589f8e",
			source: "999d0458cf4de3da91563e91d2a3f904d7d947f7b18bbb5eb5b5fa39dce4854d",
			executable: "25c3180664ff191d59e9c50c66554639fecdfa8a3ce9c3747eec3779ff95258d",
		},
	],
	[
		"links-the-change-to-its-issue",
		{
			original: "f1a7118a54fc6f3207ca5503e2514c7dd13e6c010f3a121cf8f2826503aa0b9c",
			source: "483a2bf6088c3bec94ce82bc5574a0cc9e9f1b37591b3711ab699d08a594aa9f",
			executable: "60df1a93b14e0a37e49fccc08066e050536b6bfc41743cbb7f72191fd7dd7375",
		},
	],
	[
		"merged-past-unresolved-review-threads",
		{
			original: "22ab975bb83d1426a7f6a9404a8c0886de274f0d3eafd9e8da391dc49fc5a558",
			source: "7881f2f2cc6e8af8110298ff615f4c82fac404399977dea5af3a9e83105dd6bc",
			executable: "b0538f650c007f95a0b71f23db901dfaf0f7946a8d496950b0ab765a386e8480",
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
			source: "f0080eaaafa49764f582675d35e8dd4a5657631abfa3fd9d6498f61292924daf",
			executable: "6fb618fcef06f4b683c4be547c4c9000bb9b9a9494d62b6686b0a9c7d0a6e85a",
		},
	],
	[
		"published-decisions-name-the-alternatives",
		{
			original: "65fdf3bb916858674a0f2efdae1da7e137707dd99b9ce248867b98c6550911b1",
			source: "bd952bc434123e30f25a4487916f5db8c87436999c596669debfb5a82d706103",
			executable: "1972dd9ce235b3e6c991041d283f82132b2cbc29e87067965dc04c883b489f18",
		},
	],
	[
		"ships-a-preview-with-each-new-view",
		{
			original: "b9737d5ddb2818d22884951e7caad7448c5e7db6589699069b1ecb1f18cc45f3",
			source: "86be9d303ba9f57ce5a8a86eb7c7c66a6f1cef028651f06692df829095d74429",
			executable: "211066c7bacc8802d9269c006b41bf3c0828a85dc26c4bb1226108bfad598bc6",
		},
	],
	[
		"validates-and-escapes-untrusted-input",
		{
			original: "42c78af24c77477c6d54ca7e6492e14e2c6ed95a069fb8850895d7b10bb85476",
			source: "5de9133fb3bcf5336f8dfd3e08776f489bc5ddffcf21505718d2ec40a22ed6e0",
			executable: "38445d36a36b6c2dc37e704e202ca816eb119d1d147139a76bc171b07991d371",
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
