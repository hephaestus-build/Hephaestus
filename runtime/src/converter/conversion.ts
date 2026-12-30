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

// Only reviewed packages qualify. A workspace can reuse a shipped key for different code.
export const catalog: ReadonlyMap<string, string> = new Map([
	["default", "75d7d0f9fadb1fcb8e98f05f12d4528cfe132d199c18a136e2a4d6fe839e9535"],
	["asks-answerable-questions", "185a5e733b31613f4d00d7eb3ac1d39191c1a364e4f57bd901c832f45b0fff81"],
	[
		"changes-dependencies-deliberately",
		"6031d3295dbcf068998230d09a8c0bb36d77b56ba0ccf044cc023eea9d5b85c3",
	],
	[
		"closed-issue-outcome-recorded",
		"b424bacaeb0eab06692e793e6c85dd69fc3356da8bdba40c99ce73ee67457a7b",
	],
	[
		"commit-subjects-explain-each-change",
		"2c03013fd4c4585cae592a33b1643a1793f78a9d276610a9c0179d9b959bf6c3",
	],
	[
		"commits-are-atomic-and-cohesive",
		"848b2a1fd61b2dce7b973d2e6ac74467dbd351d11fef9a7ccd44e580265d9ccf",
	],
	[
		"defers-review-asks-into-tracked-work",
		"caa58a2a3be0880b7044182c7672db3bf723e683e080390d1bf9d16d5716dca0",
	],
	[
		"engaging-with-inline-review-comments",
		"bdd2bfa55bcd031fb10c9468a68f132f7370c973e7cb41afe6106bdf49589f8e",
	],
	[
		"links-the-change-to-its-issue",
		"f1a7118a54fc6f3207ca5503e2514c7dd13e6c010f3a121cf8f2826503aa0b9c",
	],
	[
		"merged-past-unresolved-review-threads",
		"22ab975bb83d1426a7f6a9404a8c0886de274f0d3eafd9e8da391dc49fc5a558",
	],
	[
		"merges-only-after-approval",
		"da2ff868ddeb49b614b6b077e1fd1c080a40c5251870d30dc21e40ffcd392131",
	],
	[
		"plans-the-work-in-an-issue-first",
		"cf8dbdd220ba85dc6726e5141d875446308c4decb0159fc8ce4fa21f77626086",
	],
	[
		"published-decisions-name-the-alternatives",
		"65fdf3bb916858674a0f2efdae1da7e137707dd99b9ce248867b98c6550911b1",
	],
	[
		"ships-a-preview-with-each-new-view",
		"b9737d5ddb2818d22884951e7caad7448c5e7db6589699069b1ecb1f18cc45f3",
	],
	[
		"validates-and-escapes-untrusted-input",
		"42c78af24c77477c6d54ca7e6492e14e2c6ed95a069fb8850895d7b10bb85476",
	],
]);

// These files belong to the one-time conversion. Later revisions go through adoption.
// A release missing a reviewed replacement must fail before it can change any selection.
const replacements = [
	"changes-dependencies-deliberately",
	"defers-review-asks-into-tracked-work",
	"commits-are-atomic-and-cohesive",
	"links-the-change-to-its-issue",
	"plans-the-work-in-an-issue-first",
	"asks-answerable-questions",
	"closed-issue-outcome-recorded",
	"published-decisions-name-the-alternatives",
	"merges-only-after-approval",
	"merged-past-unresolved-review-threads",
	"ships-a-preview-with-each-new-view",
	"validates-and-escapes-untrusted-input",
	"default",
	"commit-subjects-explain-each-change",
	"engaging-with-inline-review-comments",
];
export const shipped = new Map(
	replacements.map((workflow) => {
		const file = new URL(`workflows/${workflow}.ts`, import.meta.url);
		const files = Object.freeze({ "workflow.ts": readFileSync(file, "utf8") });
		return [workflow, { workflow, files, digest: packageDigest(files) }] as const;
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
	const match = [...catalog].find(([, digest]) => digest === original.digest);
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
