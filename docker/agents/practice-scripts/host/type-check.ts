import { spawnSync } from "node:child_process";
import { existsSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { createRequire } from "node:module";
import { tmpdir } from "node:os";
import path from "node:path";

import type { Failure, WorkflowPackage } from "./contract.ts";

const FILE = /^(?:[\w-]+\/)*[\w.-]+\.ts$/u;
const DIAGNOSTIC = /^(?<file>.+?)\((?<line>\d+),(?<column>\d+)\): error TS\d+: (?<message>.*)$/gmu;
const require = createRequire(import.meta.url);

function failed(message: string, at = "workflow.ts:1:1"): Failure {
	return { reason: "WORKFLOW_FAILED", message, at };
}

/** Checks saved sources with the release's declarations, without loading or running the program. */
export function checkTypes(workflow: WorkflowPackage): Failure | undefined {
	const files = Object.keys(workflow.files).toSorted();
	if (
		!files.includes("workflow.ts") ||
		files.some((file) => !FILE.test(file) || file.includes(".."))
	) {
		return failed("The workflow needs workflow.ts and valid TypeScript file paths.");
	}
	const directory = mkdtempSync(path.join(tmpdir(), "workflow-types-"));
	try {
		for (const file of files) {
			const source = workflow.files[file];
			if (source === undefined) {
				return failed("The workflow file is missing.", `${file}:1:1`);
			}
			const destination = path.join(directory, file);
			mkdirSync(path.dirname(destination), { recursive: true });
			writeFileSync(destination, source);
		}
		const compiler = path.join(
			path.dirname(require.resolve("typescript/package.json")),
			"bin",
			"tsc",
		);
		const declarations = path.resolve(import.meta.dirname, "../lib/index.d.ts");
		const entry = existsSync(declarations)
			? declarations
			: path.resolve(import.meta.dirname, "../lib/index.ts");
		writeFileSync(
			path.join(directory, "tsconfig.json"),
			JSON.stringify({
				compilerOptions: {
					target: "ES2024",
					module: "ESNext",
					moduleResolution: "Bundler",
					allowImportingTsExtensions: true,
					erasableSyntaxOnly: true,
					noEmit: true,
					strict: true,
					skipLibCheck: true,
					types: [],
					paths: { "@hephaestus/workflow": [entry] },
				},
				files,
			}),
		);
		const checked = spawnSync(
			process.execPath,
			[compiler, "--pretty", "false", "--project", "tsconfig.json"],
			{
				cwd: directory,
				env: {},
				encoding: "utf8",
				timeout: 20_000,
				maxBuffer: 256 * 1024,
			},
		);
		if (checked.status === 0) {
			return undefined;
		}
		if (checked.error !== undefined) {
			return failed("The workflow type check could not finish.");
		}
		for (const { groups } of checked.stdout.matchAll(DIAGNOSTIC)) {
			const { file, line, column, message } = groups ?? {};
			if (
				file !== undefined &&
				line !== undefined &&
				column !== undefined &&
				message !== undefined &&
				files.includes(file)
			) {
				return failed(message, `${file}:${line}:${column}`);
			}
		}
		return failed("The workflow type check could not finish.");
	} catch {
		return failed("The workflow type check could not start.");
	} finally {
		rmSync(directory, { recursive: true, force: true });
	}
}
