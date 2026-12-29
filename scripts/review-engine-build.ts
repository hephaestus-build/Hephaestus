import { execFileSync } from "node:child_process";
import { createHash } from "node:crypto";
import { readFileSync } from "node:fs";
import path from "node:path";

import { CAPTURE_LIMIT_BYTES } from "./lib/process.ts";

const guide = "docs/contributor/practice-feedback-language.mdx";
const runtime = "server/application/src/main/resources/agent/";
const feedback = "server/application/src/main/resources/workflows/feedback.ts";

/** Sources packaged with the review runner or loaded by its driver. Conversation and report code share the image. */
function engineInput(file: string): boolean {
	if (file.endsWith(".test.ts") || file.endsWith(".spec.ts")) {
		return false;
	}
	if (file === guide || file === feedback || file.startsWith("docker/agents/")) {
		return true;
	}
	if (!file.startsWith(runtime)) {
		return false;
	}
	const name = file.slice(runtime.length);
	if (name === "feedback-style.md") {
		return true;
	}
	return /^(?:pi-|review-|gateway-|driver|sandbox-paths)[^/]*\.(?:ts|json|md)$/u.test(name);
}

export function reviewEngineInputs(root: string): string[] {
	const paths = execFileSync(
		"git",
		["ls-files", "-z", "--", "docker/agents", runtime, guide, feedback],
		{
			cwd: root,
			encoding: "utf8",
			maxBuffer: CAPTURE_LIMIT_BYTES,
		},
	);
	return paths.split("\0").filter(engineInput).toSorted();
}

/** Keep the same section and line endings as FeedbackWritingGuide.section in the server. */
function writingFeedback(document: string): string {
	const text = document.replaceAll("\r\n", "\n");
	const heading = "## Writing feedback\n";
	const start = text.indexOf(heading);
	if (start === -1) {
		throw new Error("Missing feedback writing guide");
	}
	const end = text.indexOf("\n## ", start + heading.length);
	return text.slice(start, end === -1 ? undefined : end).trim();
}

export function reviewEngineBuild(root: string): string {
	const hash = createHash("sha256");
	for (const file of reviewEngineInputs(root)) {
		const input = readFileSync(path.join(root, file));
		hash
			.update(file)
			.update("\0")
			.update(
				createHash("sha256")
					.update(file === guide ? writingFeedback(input.toString("utf8")) : input)
					.digest(),
			);
	}
	return hash.digest("hex");
}

if (import.meta.main) {
	console.log(reviewEngineBuild(process.cwd()));
}
