import { readFileSync } from "node:fs";

import { asRecord, isRecord, parseJson } from "./lib/json.ts";

const dockerfile = readFileSync("runtime/Dockerfile", "utf8");
const packageJson = asRecord(parseJson(readFileSync("package.json", "utf8")), "package.json");
const problems: string[] = [];

function dockerArg(name: string): string {
	const value = new RegExp(`^ARG ${name}=(?<value>\\S+)$`, "mu").exec(dockerfile)?.groups?.value;
	if (value === undefined) {
		problems.push(`runtime/Dockerfile: missing ARG ${name}.`);
		return "";
	}
	return value;
}

const nodeVersion = dockerArg("NODE_VERSION");
const devEngines = isRecord(packageJson.devEngines) ? packageJson.devEngines : {};
const devEnginesRuntime = isRecord(devEngines.runtime) ? devEngines.runtime : {};
const repoNodeVersion = devEnginesRuntime.version;
if (repoNodeVersion !== nodeVersion) {
	problems.push(
		`package.json#devEngines.runtime pins Node ${String(repoNodeVersion)} but the runtime image pins ${nodeVersion}.`,
	);
}
const nodeBase =
	/^FROM node:\$\{NODE_VERSION\}-trixie-slim@(?<digest>sha256:[a-f0-9]{64})(?: AS [\w-]+)?$/mu.exec(
		dockerfile,
	);
if (!nodeBase) {
	problems.push("runtime/Dockerfile: Node base must be pinned by a 64-character digest.");
}

for (const file of [
	"scripts/capacity-fixture.ts",
	"scripts/capacity-bench/post-render.ts",
	"scripts/release-upgrade-test.ts",
]) {
	const image = /"node:(?<version>[\d.]+)-trixie-slim@(?<digest>sha256:[a-f0-9]{64})"/u.exec(
		readFileSync(file, "utf8"),
	)?.groups;
	if (image?.version !== nodeVersion || image.digest !== nodeBase?.groups?.digest) {
		problems.push(`${file}: Node version and base digest must match runtime/Dockerfile.`);
	}
}

if (!dockerfile.includes("# renovate: datasource=node-version depName=node")) {
	problems.push("runtime/Dockerfile: missing the Renovate marker of the Node version.");
}

if (problems.length > 0) {
	for (const problem of problems) {
		console.error(`error: ${problem}`);
	}
	process.exit(1);
}

console.log(
	`Runtime pins agree: Node ${nodeVersion} (image, toolchain, capacity and upgrade tests).`,
);
