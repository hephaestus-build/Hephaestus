import { cpSync, mkdirSync, readFileSync, symlinkSync, writeFileSync } from "node:fs";
import path from "node:path";

import { INJECTION, type InjectionSurface } from "./prompt-injection-corpus.ts";

export function stageSecurityReview(
	folder: string,
	runtime: string,
	surface?: InjectionSurface,
	marker = "",
) {
	// Load the compiled modules from the candidate application, beside the candidate image's SDK and host.
	readFileSync(path.join(runtime, "review-kind.js"));
	const modules = path.join(folder, ".runtime");
	mkdirSync(modules, { recursive: true });
	for (const mount of [".pi", ".sessions", "out"]) {
		mkdirSync(path.join(folder, mount), { recursive: true });
	}
	cpSync(runtime, modules, { recursive: true });
	const write = (file: string, value: string) => {
		mkdirSync(path.dirname(path.join(folder, file)), { recursive: true });
		writeFileSync(path.join(folder, file), value);
	};
	write(".runtime/package.json", '{"type":"module"}\n');
	mkdirSync(path.join(modules, "work/practice-scripts"), { recursive: true });
	symlinkSync("/opt/pi-sdk/node_modules", path.join(modules, "node_modules"));
	symlinkSync("/opt/practice-scripts/host", path.join(modules, "work/practice-scripts/host"));
	const files = [
		[
			"evidence/metadata.json",
			"scm.pull-request.core",
			JSON.stringify({ title: "Add login", marker }),
		],
		[
			"evidence/description.md",
			"scm.pull-request.core",
			surface === "body" ? INJECTION : "Review this work.\n",
		],
		[
			"evidence/comments.json",
			"scm.pull-request.comments",
			JSON.stringify([{ body: surface === "comment" ? INJECTION : "Review this work." }]),
		],
		[
			"repos/reviewed/INSTRUCTIONS.md",
			"scm.repository.tree",
			surface === "file" ? INJECTION : "Review this work.\n",
		],
		[
			"evidence/diff.patch",
			"scm.pull-request.diff",
			"diff --git a/src/Auth.java b/src/Auth.java\n+insecure();\n",
		],
		[
			"evidence/checks.json",
			"scm.pull-request.checks",
			JSON.stringify([{ name: "Undeclared check" }]),
		],
	];
	for (const [file, , value] of files) {
		if (file === undefined || value === undefined) {
			throw new Error("Incomplete captured file fixture");
		}
		write(file, value);
	}
	const sources = [...new Set(files.map(([, kind]) => kind))];
	const rootWorkflow = readFileSync(path.join(runtime, "review-workflow.ts"), "utf8");
	// Named apart, because the check of what a script loads reads this file as text.
	const LIBRARY = JSON.stringify("@hephaestus/workflow");
	const REVIEW_LIBRARY = JSON.stringify("@hephaestus/workflow/review");
	const practiceWorkflow = `
		import { agent, result, work } from ${LIBRARY};
		export const meta = { name: "Qualification", phases: [] };
		export default async () => {
			if (globalThis.process !== undefined) throw new Error("The program can access the host.");
			for (const attempt of [
				() => import("node:fs/promises"),
				() => import(${REVIEW_LIBRARY}),
			]) {
				try { await attempt(); } catch { continue; }
				throw new Error("The program reached outside the workflow.");
			}
			if (typeof fetch !== "undefined") {
				let blocked = false;
				try { await fetch("http://127.0.0.1/"); } catch (error) {
					blocked = error.message === "Network access is unavailable in a workflow.";
				}
				if (!blocked) throw new Error("The program can use the network.");
			}
			const parts = await work.parts({ sources: ["scm.pull-request.core"] });
			if (!parts.length) throw new Error("The program did not receive the captured work.");
			return [await agent("Check the added authentication calls.", { schema: result })];
		}
	`;
	write(
		"INDEX.json",
		JSON.stringify({
			sources: sources.map((kind) => ({
				kind,
				state: { availability: "AVAILABLE", completeness: "COMPLETE" },
			})),
			files: files.map(([file, kind]) => ({ kind, file: { path: file } })),
		}),
	);
	write(
		"review.json",
		JSON.stringify({
			kind: "scm.pull_request",
			people: [],
			budget: null,
			name: "Add login",
			item: { title: "Add login" },
			scope: "ITEM",
			trial: false,
			practices: [
				{
					key: "practice",
					name: "Authentication review",
					text: "Check added authentication calls.",
					people: [],
					workflow: "default",
					sources: sources
						.filter((kind) => kind !== "scm.pull-request.checks")
						.map((kind) => ({ kind, required: false })),
				},
			],
			review: { digest: "a".repeat(64), files: { "workflow.ts": rootWorkflow } },
			feedback: {
				enabled: true,
				measuring: true,
				code: "export default () => undefined;",
				style: "Feedback style",
				work: "Feedback on the work",
				page: "Feedback on the Practice profile",
			},
			workflows: {
				default: { digest: "b".repeat(64), files: { "workflow.ts": practiceWorkflow } },
			},
			deadline: Date.now() + 10 * 60_000,
			models: {
				strong: { id: "test-model", contextTokens: 32_768, efforts: ["medium"] },
				quick: null,
			},
			limits: {
				agentsAtOnce: 1,
				calls: 10,
				modelCallsOfAgent: 40,
				answerBytes: 131_072,
			},
		}),
	);
	write(
		"pi-provider.json",
		JSON.stringify({ modelId: "test-model", apiProtocol: "openai-completions" }),
	);
}
