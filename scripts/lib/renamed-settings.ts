import { readFile } from "node:fs/promises";
import path from "node:path";

const LIST = path.resolve(
	import.meta.dirname,
	"../../server/application/src/main/resources/META-INF/renamed-settings.properties",
);

/** The old name of each renamed setting, both environment variables and properties. */
export async function oldSettingNames(): Promise<string[]> {
	const list = await readFile(LIST, "utf8");
	return list
		.split("\n")
		.flatMap((line) => /^(?<before>[\w.-]+)=/u.exec(line)?.groups?.before ?? []);
}

/** The environment variables that got a new name, as [old, new]. The server refuses to start on the same list. */
export async function renamedVariables(): Promise<[string, string][]> {
	const list = await readFile(LIST, "utf8");
	return list.split("\n").flatMap((line) => {
		const pair = /^(?<before>[A-Z][A-Z0-9_]*)=(?<after>[A-Z][A-Z0-9_]*)$/u.exec(line)?.groups;
		return pair?.before === undefined || pair.after === undefined
			? []
			: [[pair.before, pair.after] satisfies [string, string]];
	});
}
