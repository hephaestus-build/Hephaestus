import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import { z } from "zod";

import { publish } from "#src/graph/publish.ts";
import { catalog, convert, select, shipped } from "./conversion.ts";

const identifier = z
	.string()
	.regex(/^[1-9][0-9]{0,18}$/u)
	.refine((value) => BigInt(value) <= 9_223_372_036_854_775_807n);
const inventory = z.strictObject({
	workspace: identifier,
	versions: z.array(
		z.strictObject({
			workspace: identifier,
			id: identifier,
			key: z
				.string()
				.max(64)
				.regex(/^[a-z0-9]+(?:-[a-z0-9]+)*$/u),
			version: z.int32().positive(),
			digest: z.string(),
			files: z.unknown(),
		}),
	),
	pins: z.array(
		z.strictObject({
			workspace: identifier,
			practiceVersion: identifier,
			state: z.enum(["ACTIVE", "STOPPED", "DRAFT"]),
			workflow: identifier.nullable(),
			script: z.boolean(),
		}),
	),
});

export function verifyExecutable(workflow: string, executable: string) {
	const digest = createHash("sha256").update(executable).digest("hex");
	if (digest !== catalog.get(workflow)?.executable) {
		throw new Error(`The reviewed executable for ${workflow} changed.`);
	}
	return digest;
}
export function packages() {
	return [...shipped.values()].map((item) => {
		const runtimePackage = {
			...publish(`${item.workflow}.ts`, item.files["workflow.ts"]),
			dependencies: [],
		};
		return {
			...item,
			runtimePackage,
			executableDigest: verifyExecutable(item.workflow, runtimePackage.source),
		};
	});
}

// Use one immutable snapshot. The writer resolves each selected original ID through its successor.
export function migrate(input: unknown) {
	const parsed = inventory.safeParse(input);
	if (!parsed.success) {
		throw new Error("Invalid workflow inventory.");
	}
	const { workspace, versions, pins } = parsed.data;
	if (
		new Set(pins.map((pin) => pin.practiceVersion)).size !== pins.length ||
		pins.some((pin) => pin.workspace !== workspace)
	) {
		throw new Error("Invalid practice pins.");
	}
	const numbers = new Set(versions.map((row) => `${row.key}:${row.version}`));
	const digests = new Set(versions.map((row) => `${row.key}:${row.digest}`));
	if (numbers.size !== versions.length || digests.size !== versions.length) {
		throw new Error("Duplicate workflow versions.");
	}
	const rows = versions.map(convert);
	const heads = select(
		workspace,
		rows,
		pins.filter((pin) => !pin.script),
	);
	return {
		workspace,
		packages: packages(),
		versions: rows.map((row) => {
			const { id, key, version, digest } = row.original;
			const original = { id, key, version, digest };
			return row.state === "converted"
				? { ...original, state: row.state, workflow: row.workflow }
				: { ...original, state: row.state, reason: row.reason };
		}),
		heads,
		pins: pins.map((pin) => ({ ...pin, ...(pin.script ? { reason: "LEGACY_SCRIPT" } : {}) })),
	};
}

if (import.meta.main) {
	try {
		const input: unknown = JSON.parse(readFileSync(0, "utf8"));
		process.stdout.write(`${JSON.stringify(migrate(input))}\n`);
	} catch {
		// Parser errors can contain private source text.
		console.error(
			"Could not convert the workspace. Check the inventory and the shipped workflow packages.",
		);
		process.exitCode = 1;
	}
}
