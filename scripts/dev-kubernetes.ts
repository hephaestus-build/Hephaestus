/** Host JVM development uses an existing runtime on the same machine. */
import path from "node:path";

import { defaultPort, MANAGEMENT_OFFSET } from "./dev-env.ts";
import { positivePort, readEnvFile } from "./lib/env.ts";
import { run } from "./lib/process.ts";

const ROOT = path.join(import.meta.dirname, "..");

export function hostEnvironment(settings: NodeJS.ProcessEnv): NodeJS.ProcessEnv {
	const server = positivePort(
		settings.SERVER_PORT ?? String(defaultPort("SERVER_PORT")),
		"SERVER_PORT",
	);
	const callback = positivePort(
		settings.HEPHAESTUS_RUNTIME_PORT ?? String(defaultPort("HEPHAESTUS_RUNTIME_PORT")),
		"HEPHAESTUS_RUNTIME_PORT",
	);
	const management = positivePort(
		settings.MANAGEMENT_PORT ?? String(server + MANAGEMENT_OFFSET),
		"MANAGEMENT_PORT",
	);
	const url = settings.HEPHAESTUS_RUNTIME_URL ?? "";
	if (!/^http:\/\/(?:127\.0\.0\.1|\[::1\]):[1-9]\d{0,4}\/?$/u.test(url)) {
		throw new Error(
			"Set HEPHAESTUS_RUNTIME_URL to the local runtime, for example http://127.0.0.1:8787",
		);
	}
	const port = positivePort(new URL(url).port || "80", "runtime port");
	if (new Set([server, callback, management, port]).size !== 4) {
		throw new Error("The runtime, callback, server and management ports must differ");
	}
	if ((settings.HEPHAESTUS_RUNTIME_TOKEN?.trim().length ?? 0) < 32) {
		throw new Error(
			"Set HEPHAESTUS_RUNTIME_TOKEN to the local runtime token of at least 32 characters",
		);
	}
	return {
		...settings,
		SERVER_PORT: String(server),
		HEPHAESTUS_RUNTIME_PORT: String(callback),
		MANAGEMENT_PORT: String(management),
		HEPHAESTUS_RUNTIME_URL: new URL(url).origin,
	};
}

if (import.meta.main) {
	const [command, profile = "local"] = process.argv.slice(2);
	if (command !== "run") {
		throw new Error("Use dev-kubernetes.ts run [profile]");
	}
	const env = hostEnvironment({
		...(await readEnvFile(path.join(ROOT, "server/.env"))),
		...process.env,
	});
	await run(
		path.join(ROOT, "server", process.platform === "win32" ? "gradlew.bat" : "gradlew"),
		[":application:bootRun", `-Pprofiles=${profile}`],
		{ cwd: path.join(ROOT, "server"), env },
	);
}
