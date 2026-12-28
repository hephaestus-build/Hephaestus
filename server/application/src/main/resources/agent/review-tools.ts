import { spawn } from "node:child_process";
import { lstat, open, realpath } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";

import { createBashToolDefinition, type ToolDefinition } from "@earendil-works/pi-coding-agent";
import { z } from "zod";

import { TOOL_SPAWN_HOOK, toolEnvironment } from "./pi-agent-sandbox.ts";
import { declaredFiles } from "./pi-declared-sources.ts";
import type { AgentTask } from "./work/practice-scripts/host/contract.ts";

export type ReviewToolSet = "four" | "six";

interface FullSearch {
	text: string;
	whole: true;
}

const PAGE_BYTES = 16_384;
const positive = z.number().int().positive().max(Number.MAX_SAFE_INTEGER);
const page = positive.default(1);
const target = z.string().default(".");
const search = z.object({
	pattern: z.string().min(1).max(2048),
	path: target,
	page,
	glob: z.string().max(512).optional(),
	ignoreCase: z.boolean().default(false),
	literal: z.boolean().default(false),
});
const matched = z.object({
	type: z.literal("match"),
	data: z.object({
		path: z.object({ text: z.string().optional() }),
		line_number: positive,
		lines: z.object({ text: z.string().optional() }),
	}),
});

function tool<S extends z.ZodType>(
	name: string,
	description: string,
	schema: S,
	execute: (
		value: z.output<S>,
		signal: AbortSignal,
	) => Promise<string | FullSearch> | string | FullSearch,
	signal: AbortSignal,
	redact: (text: string) => string,
): ToolDefinition {
	return {
		name,
		label: name,
		description,
		parameters: z.toJSONSchema(schema, { io: "input" }),
		prepareArguments: (value) => schema.parse(value),
		execute: async (_id, value, callSignal) => {
			const active = callSignal === undefined ? signal : AbortSignal.any([signal, callSignal]);
			try {
				active.throwIfAborted();
				const result = await execute(schema.parse(value), active);
				const text = typeof result === "string" ? result : result.text;
				return {
					content: [{ type: "text", text: redact(text) }],
					details: { whole: typeof result !== "string" },
				};
			} catch (error) {
				throw new Error(
					redact(error instanceof Error ? error.message : "The tool could not read the capture"),
					{ cause: error },
				);
			}
		},
	};
}

function pageOf(lines: Iterable<string>, offset: number, next: (offset: number) => string) {
	let skipped = 0;
	let bytes = 0;
	const result: string[] = [];
	for (const line of lines) {
		skipped += 1;
		if (skipped < offset) {
			continue;
		}
		const size = Buffer.byteLength(line) + 1;
		if (bytes + size > PAGE_BYTES) {
			result.push(next(skipped));
			break;
		}
		result.push(line);
		bytes += size;
	}
	return result.join("\n") || "No entries";
}

async function readPage(file: string, offset: number, signal: AbortSignal) {
	signal.throwIfAborted();
	const source = await open(file, "r");
	try {
		const buffer = Buffer.alloc(PAGE_BYTES + 1);
		const { bytesRead } = await source.read(buffer, 0, buffer.length, offset - 1);
		signal.throwIfAborted();
		const more = bytesRead > PAGE_BYTES;
		let end = Math.min(bytesRead, PAGE_BYTES);
		// Put the next offset at a UTF-8 boundary. Prefer a complete line if one fits.
		if (more) {
			let next = buffer[end] ?? 0;
			while (end > 0 && next >= 128 && next < 192) {
				end -= 1;
				next = buffer[end] ?? 0;
			}
			if (end === 0) {
				end = PAGE_BYTES;
			}
			const newline = buffer.lastIndexOf(10, end - 1);
			if (newline !== -1) {
				end = newline + 1;
			}
		}
		const content = buffer.toString("utf8", 0, end);
		return more ? `${content}\nContinue with read offset ${offset + end}.` : content;
	} finally {
		await source.close();
	}
}

function formatMatch(line: string | undefined, names: ReadonlyMap<string, string>) {
	if (line === undefined) {
		return {
			shortened: true,
			display: "A search match exceeds one page. Narrow the search and use read for its text.",
		};
	}
	const event: unknown = JSON.parse(line);
	const match = matched.safeParse(event);
	if (!match.success) {
		return null;
	}
	const { data } = match.data;
	const rawPath = data.path.text;
	const text = data.lines.text?.replace(/\r?\n$/u, "");
	const full = `${names.get(rawPath ?? "") ?? "(path unavailable)"}:${data.line_number}: ${text ?? "(non-text match)"}`;
	const display =
		full.length > 2000 ? `${full.slice(0, 2000)} … Use read for the full line.` : full;
	return { display, shortened: display !== full || text === undefined || rawPath === undefined };
}

/** A match can hold a whole generated line. Discard its JSON record once it exceeds the page bound. */
async function* boundedLines(stream: AsyncIterable<unknown>) {
	let parts: Buffer[] = [];
	let count = 0;
	for await (const chunk of stream) {
		if (!Buffer.isBuffer(chunk)) {
			throw new Error("The search did not return text");
		}
		for (let start = 0; start < chunk.length;) {
			const newline = chunk.indexOf(10, start);
			const end = newline === -1 ? chunk.length : newline;
			count += end - start;
			if (count <= PAGE_BYTES) {
				parts.push(chunk.subarray(start, end));
			}
			if (newline === -1) {
				break;
			}
			yield count <= PAGE_BYTES ? Buffer.concat(parts, count).toString("utf8") : undefined;
			parts = [];
			count = 0;
			start = newline + 1;
		}
	}
}

async function grepPage(
	files: Awaited<ReturnType<typeof declaredFiles>>,
	options: z.output<typeof search>,
	signal: AbortSignal,
	task: AgentTask,
) {
	const selected = files
		.select(options.path)
		.filter(([name]) => options.glob === undefined || path.matchesGlob(name, options.glob));
	const names = new Map<string, string>();
	for (const [name] of selected) {
		signal.throwIfAborted();
		names.set(await files.open(name), name);
	}
	const args = [
		"--no-config",
		"--json",
		"--hidden",
		"--no-ignore",
		"--text",
		"--color=never",
		...(options.literal ? ["-F"] : []),
		...(options.ignoreCase ? ["-i"] : []),
		"-e",
		options.pattern,
		"--",
	];
	let skipped = 0;
	let bytes = 0;
	let shortened = false;
	const lines: string[] = [];
	const filesToSearch = [...names.keys()];
	for (let start = 0; start < filesToSearch.length; start += 64) {
		const child = spawn("rg", [...args, ...filesToSearch.slice(start, start + 64)], {
			env: toolEnvironment(process.env),
			signal,
			stdio: ["ignore", "pipe", "ignore"],
		});
		const closed = Promise.withResolvers<number | null>();
		child.once("error", () => closed.resolve(null));
		child.once("close", closed.resolve);
		let cut = false;
		try {
			for await (const line of boundedLines(child.stdout)) {
				const match = formatMatch(line, names);
				if (match === null) {
					continue;
				}
				const { display } = match;
				shortened ||= match.shortened;
				skipped += 1;
				if (skipped < options.page) {
					continue;
				}
				const size = Buffer.byteLength(display) + 1;
				if (bytes + size > PAGE_BYTES) {
					cut = true;
					lines.push(`Continue with grep page ${skipped} and the same search arguments.`);
					break;
				}
				lines.push(display);
				bytes += size;
			}
		} finally {
			if (cut || !child.stdout.readableEnded) {
				child.kill();
			}
			await closed.promise;
		}
		const status = await closed.promise;
		if (!cut && status !== 0 && status !== 1) {
			throw new Error("The search did not finish. Check the pattern or narrow the search");
		}
		if (cut) {
			return lines.join("\n");
		}
	}
	const text = lines.join("\n") || "No matches";
	if (
		options.page === 1 &&
		options.glob === undefined &&
		!shortened &&
		files.whole(new Set(names.values())).includes("scm.repository.tree")
	) {
		task.searchedWhole(options.pattern);
		return { text, whole: true } satisfies FullSearch;
	}
	return text;
}

// Keep Git's repository configuration below the settings in SandboxGitHardening.
const gitConfig = {
	"core.hooksPath": "/nonexistent",
	"core.fsmonitor": "false",
	"core.sshCommand": "",
	"core.askPass": "",
	"core.editor": "",
	"core.pager": "cat",
	"core.gitProxy": "",
	"sequence.editor": "",
	"credential.helper": "",
	"diff.external": "",
	"protocol.ext.allow": "never",
};
const gitEnvironment = Object.fromEntries(
	Object.entries(gitConfig).flatMap(([key, value], index) => [
		[`GIT_CONFIG_KEY_${index}`, key],
		[`GIT_CONFIG_VALUE_${index}`, value],
	]),
);

function bashTool(
	cwd: string,
	scratch: string,
	outputs: Set<string>,
	signal: AbortSignal,
	redact: (text: string) => string,
): ToolDefinition {
	const bash = createBashToolDefinition(cwd, {
		exposeSessionEnvironment: false,
		spawnHook: (context) => {
			const clean = TOOL_SPAWN_HOOK(context);
			return {
				...clean,
				cwd,
				env: {
					...clean.env,
					...gitEnvironment,
					GIT_CONFIG_COUNT: String(Object.keys(gitConfig).length),
					GIT_TERMINAL_PROMPT: "0",
					GIT_ATTR_NOSYSTEM: "1",
					TMPDIR: scratch,
				},
			};
		},
	});
	const args = z.object({ command: z.string(), timeout: z.number().positive().optional() });
	const output = z.object({ exit_code: z.number(), wall_time_seconds: z.number() });
	return {
		name: bash.name,
		label: bash.label,
		description: bash.description,
		parameters: bash.parameters,
		outputSchema: bash.outputSchema,
		constrainedSampling: bash.constrainedSampling,
		execute: async (id, value, callSignal, _update, context) => {
			const active = callSignal === undefined ? signal : AbortSignal.any([signal, callSignal]);
			try {
				const result = await bash.execute(
					id,
					args.parse(value),
					active,
					({ details }) => {
						if (details?.fullOutputPath !== undefined) {
							outputs.add(details.fullOutputPath);
						}
					},
					context,
				);
				const file = result.details?.fullOutputPath;
				if (file !== undefined) {
					outputs.add(file);
				}
				const content = result.content.map((item) =>
					item.type === "text" ? { ...item, text: redact(item.text) } : item,
				);
				const structured = output.safeParse(result.structuredContent).data;
				return {
					...result,
					content,
					structuredContent:
						structured === undefined
							? undefined
							: {
									...structured,
									output: content
										.flatMap((item) => (item.type === "text" ? [item.text] : []))
										.join("\n"),
									truncated: file !== undefined,
									...(file === undefined ? {} : { full_output_path: file }),
								},
				};
			} catch (error) {
				throw new Error(
					redact(error instanceof Error ? error.message : "The command did not finish"),
					{ cause: error },
				);
			}
		},
	};
}

export async function reviewTools(
	folder: string,
	cwd: string,
	scratch: string,
	outputs: Set<string>,
	index: ReadonlyMap<string, string>,
	task: AgentTask,
	redact: (text: string) => string,
	toolSet: ReviewToolSet,
) {
	if (task.reads === false) {
		return [];
	}
	const files = await declaredFiles(folder, index, task.reads.sources);
	const source = task.reads.sources[0];
	const partOptions = source === undefined ? "" : `{ sources: [${JSON.stringify(source)}] }`;
	if (toolSet === "six") {
		await files.populate(cwd);
	}
	const scoped = <S extends z.ZodType>(
		name: string,
		description: string,
		schema: S,
		execute: (
			value: z.output<S>,
			signal: AbortSignal,
		) => Promise<string | FullSearch> | string | FullSearch,
	) => tool(name, description, schema, execute, task.signal, redact);
	const listing = (name: string, offset: number, pattern?: string) =>
		pageOf(
			files
				.select(name)
				.map(([file]) => file)
				.filter((file) => pattern === undefined || path.matchesGlob(file, pattern)),
			offset,
			(next) => `Continue with page ${next} and the same arguments.`,
		);
	return [
		scoped(
			"read",
			"Read captured text. Offset is a one-based byte position.",
			z.object({ path: z.string(), offset: page }),
			async ({ path: name, offset }, signal) => {
				if (outputs.has(name)) {
					const file = await lstat(name);
					const temp = await realpath(tmpdir());
					if (file.isFile() && path.dirname(await realpath(name)) === temp) {
						return readPage(name, offset, signal);
					}
					throw new Error("The shell output is unavailable");
				}
				return readPage(await files.open(name), offset, signal);
			},
		),
		scoped(
			"grep",
			"Search captured text by regular expression or literal. Preserve the search arguments when continuing.",
			search,
			async (value, signal) => grepPage(files, value, signal, task),
		),
		scoped(
			"find",
			"Find captured files by glob.",
			z.object({ path: target, pattern: z.string().max(512), page }),
			({ path: name, pattern, page: offset }) => listing(name, offset, pattern),
		),
		...(toolSet === "six"
			? [
					scoped(
						"ls",
						"List captured file paths.",
						z.object({ path: target, page }),
						({ path: name, page: offset }) => listing(name, offset),
					),
					bashTool(cwd, scratch, outputs, task.signal, redact),
				]
			: [
					scoped(
						"run",
						"Give the body of an async TypeScript function. Use work and await in the body. " +
							"Return a JSON value. Imports and exports are errors. " +
							`Example: return (await work.parts(${partOptions})).length;`,
						z.object({ program: z.string().min(1).max(32_768) }),
						async ({ program }, signal) => {
							const result = await task.run(program);
							signal.throwIfAborted();
							if ("error" in result) {
								throw new Error(result.error);
							}
							return JSON.stringify(result.value);
						},
					),
				]),
	];
}
