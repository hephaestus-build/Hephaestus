import nodePath from "node:path";

export const root = "de.tum.cit.aet.hephaestus";
export const application = "server/application/";
export const javaRoot = `${application}src/main/java/`;
export const main = `${javaRoot}${root.replaceAll(".", "/")}/`;
export const testRoot = main.replace("/main/", "/test/");
/** Applied changelogs name these migration classes, so they never change their package. */
export const frozenRoot = `${application}src/migrations/java/`;
export type Sources = ReadonlyMap<string, string>;

// Keys in a move are Git paths. Convert native filesystem results before indexing them.
export function repositoryPath(file: string) {
	return file.replaceAll("\\", "/");
}

export function packageName(file: string) {
	return nodePath.posix.dirname(file.split("/java/").at(-1) ?? "").replaceAll("/", ".");
}
export function typeName(file: string) {
	return `${packageName(file)}.${nodePath.posix.basename(file, ".java")}`;
}
