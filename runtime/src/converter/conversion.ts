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
			source: "8c0edba10f59446c24b8259825f087add780265d16db71926dca9ebe8bbe06ef",
			executable: "d63c0f4911d78da3e3c6a8511f6f97d6c6aaa12d3bb44c8cef4d0e78eb459003",
		},
	],
	[
		"asks-answerable-questions",
		{
			source: "4daa0d5bc5bc2f500d6914686bf422bedb19a30389a790689e602aa355c829b4",
			executable: "0b0bde2c817ebefb4d870af71670192ea981c46fcbdad26f0cd37d2892dd8d7b",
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
			source: "92f2677fe8497147e4e5304ea7ec28aef6a1e23e9c6e40dc9c4c4a8a9c29aa99",
			executable: "716a3a4365ad3dfdeb73ac399db7a256c874e902c1bdc91d8a2a35a925269aa2",
		},
	],
	[
		"commit-subjects-explain-each-change",
		{
			source: "69be04098bce20623422bd6a2e69609b97e48ca3ccea019a5afce5e5819cf19a",
			executable: "7b9be4071a30aece11afa4e26f2758096f1a5d38cfb16afc002a816fc63f0195",
		},
	],
	[
		"commits-are-atomic-and-cohesive",
		{
			source: "ff54e86ddeff129473f8929a5640d04c08d126edf988fe2e795c7719906e282a",
			executable: "514d133b9843d17fe5e48649e67ca63a462e3386303bc0597b87f6a5661f63aa",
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
			source: "16f1130e87e62d8e35c9754e552f1cf91b370912a5199b60d7d90818c76b13d8",
			executable: "cab7444379d7b65639944502574bba1f39aecdeff7bd9c041b3410c2a1edf50b",
		},
	],
	[
		"merges-only-after-approval",
		{
			source: "672d8731221e66a75d69c885eeead949708c02383ce2bd51683a4d09427435b5",
			executable: "37e7df188d7e2c89bb251a26d7a0440bb64a28e22ebfd6338dae8b7a1ffbecf1",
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
			source: "bd952bc434123e30f25a4487916f5db8c87436999c596669debfb5a82d706103",
			executable: "1972dd9ce235b3e6c991041d283f82132b2cbc29e87067965dc04c883b489f18",
		},
	],
	[
		"ships-a-preview-with-each-new-view",
		{
			source: "86be9d303ba9f57ce5a8a86eb7c7c66a6f1cef028651f06692df829095d74429",
			executable: "211066c7bacc8802d9269c006b41bf3c0828a85dc26c4bb1226108bfad598bc6",
		},
	],
	[
		"validates-and-escapes-untrusted-input",
		{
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
