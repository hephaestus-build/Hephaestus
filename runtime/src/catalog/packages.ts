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
			source: "2c6f1c13bebff55ea8178f955f68a6f88dffd966e6fd124fea853aa187e66f80",
			executable: "545e313c5a99e6996f6e9d6d6caa78b1d9d010cc5369f01a8f075306f3a57d1a",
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
			source: "8a63d44120f0f42e6d7a6b927e6f60bd6a5ea9875ea0a6770fc3bfa74e5e3980",
			executable: "81bb031334cd2c407526981fdf34014f30472848426e7bb83cdd184dae0b2f98",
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
			source: "0636053ab964a3935177e3c0daa42adfbce7e047f2d86b303979563f0a1b40a8",
			executable: "6d2616135e668acd658ac555c2e44dc16a4f0a0f51f19fa1f3a23f4c8f7960d5",
		},
	],
	[
		"merges-only-after-approval",
		{
			source: "9a0b6a90f3f8e5cf39282794bd5fdc0b25f9b1ca24fccfe03b9d35854c6f9c01",
			executable: "746e1ac3d58231613cfad36115ed18980709060ee59c4c70c3baaadad12457f3",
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
			source: "ef71487a0f7aaf2c9d5e9177437b606f5d50d759d1a18525cf2bede4c089f24f",
			executable: "0a5e030c3ea9c84616a9cf8eb3a89716ccb3c3b128127277b59eb194ed1bcbb7",
		},
	],
	[
		"validates-and-escapes-untrusted-input",
		{
			source: "27884b96acd19de658875d8066fdaf7b2491816543c32e4daa5df4016bdbdff7",
			executable: "6dbe612d0f3b818262029e479885f43183d462203ad2cb1109ddaeeb80913336",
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
