import type { LinkOptions } from "@tanstack/react-router";

import type { Command } from "@/app/shell/commands/command-list";
import { isRecord } from "@/lib/is-record";

import type { PageToOpen } from "@/lib/page-tools/browser-tools";

/** A page of this workspace, or the person's own settings. Never another workspace or the instance. */
function inScope(link: LinkOptions, workspaceSlug: string | undefined): boolean {
	// The settings open over the page that the person is on.
	if (link.to === ".") {
		return true;
	}
	const params: unknown = link.params;
	return (
		workspaceSlug !== undefined &&
		typeof link.to === "string" &&
		link.to.startsWith("/w/$workspaceSlug/") &&
		isRecord(params) &&
		params.workspaceSlug === workspaceSlug
	);
}

/**
 * The pages that `open_page` lists (ADR 0170 decision 7): commands that navigate, to a page of the
 * workspace that the app shows or to the person's own settings, without a page whose load writes.
 * Each keeps the command's fixed id and label.
 */
export function openablePages(
	commands: readonly Command[],
	workspaceSlug: string | undefined,
): PageToOpen[] {
	return commands.flatMap((command) =>
		command.kind === "page" &&
		command.loadWrites === undefined &&
		inScope(command.link, workspaceSlug)
			? [{ id: command.id, label: command.label }]
			: [],
	);
}
