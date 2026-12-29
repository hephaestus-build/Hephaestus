import environment from "@/environment";

const APP_NAME = "Hephaestus";

const SEPARATOR = " · ";

/** Tells the tab of a deployment that is not production from the others. */
const { nameBesideProduction } = environment.deployment;
const ENVIRONMENT = nameBesideProduction === undefined ? [] : [nameBesideProduction];

/** `"AI usage · Instance administration · Hephaestus"` — page name first, because a narrow tab truncates from the end. */
export function pageTitle(...parts: string[]): string {
	return [...ENVIRONMENT, ...parts, APP_NAME].join(SEPARATOR);
}

/** The page alone, as its title names it: `"Practice profile · Hephaestus"` becomes `"Practice profile"`. */
export function pageOfTitle(title: string): string {
	const prefix = ENVIRONMENT.map((name) => `${name}${SEPARATOR}`).join("");
	const suffix = `${SEPARATOR}${APP_NAME}`;
	const page = title.startsWith(prefix) ? title.slice(prefix.length) : title;
	return page.endsWith(suffix) ? page.slice(0, -suffix.length) : page;
}

export function instanceAdminHead(page: string) {
	return () => ({ meta: [{ title: pageTitle(page, "Instance administration") }] });
}

export function workspaceAdminHead(page: string) {
	return () => ({ meta: [{ title: pageTitle(page, "Admin") }] });
}

/**
 * `"Practice profile · Hephaestus"`. A page names no scope: the workspace is where the reader already
 * is, and the admin consoles say theirs because they are a step away from it. Every route a reader
 * can land on sets one, because a tab, a history entry and a screen reader's page announcement all
 * read the title and nothing else (WCAG 2.2 SC 2.4.2).
 */
export function pageHead(page: string) {
	return () => ({ meta: [{ title: pageTitle(page) }] });
}
