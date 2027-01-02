import { type LinkOptions, linkOptions } from "@tanstack/react-router";
import type { ReactElement } from "react";
import type { LinkedLearningEntry, ManagedLearningEntry } from "@/api/types.gen";
import type { Command } from "@/app/shell/commands/command-list";
import type { Place } from "@/areas/context/items/hooks/use-places";

/**
 * The headings of the pages that workspace data names, in this order, after the command list's own.
 */
export const DATA_PAGE_GROUPS = [
	"My reviews",
	"Practices",
	"Repositories",
	"Projects",
	"Learning resources",
	"Members",
] as const;

export type DataPageGroup = (typeof DATA_PAGE_GROUPS)[number];

/**
 * A page that workspace data names, such as one practice. Its label comes from data, so it is not a
 * command: the browser assistant's `open_page` lists only the command list, never text from data
 * (ADR 0170 decision 7).
 */
export interface DataPage {
	kind: "data-page";
	/** Names the workspace and the record, so a recent entry from another workspace finds no page here. */
	id: string;
	label: string;
	group: DataPageGroup;
	mark?: ReactElement;
	keywords: readonly string[];
	link: LinkOptions;
	/** What a load of the page records, as for a page of the command list. */
	loadWrites?: string;
}

/** A page that the palette can list under Recent: a command's page or a page that data names. */
export type PalettePage = Extract<Command, { kind: "page" }> | DataPage;

export interface DataPageInputs {
	workspaceSlug: string;
	/** At least an admin of the workspace. */
	isAdmin: boolean;
	practicesEnabled: boolean;
	/** The practices that the workspace uses, as Learning lists them. */
	practices?: readonly Pick<LinkedLearningEntry, "key" | "name">[];
	/** Every practice of the workspace, as the lists of Learning read it. Only an admin can read it. */
	managedPractices?: readonly Pick<ManagedLearningEntry, "key" | "name">[];
	places?: readonly Place[];
}

export const PLACE_GROUPS = {
	repository: "Repositories",
	project: "Projects",
} satisfies Record<Place["filter"], (typeof DATA_PAGE_GROUPS)[number]>;

/**
 * The pages that the workspace's data names, for one person. Like the command list, it offers what
 * the sidebar offers for the same role: a member gets their practices, and only an admin gets the
 * administration pages, whatever data the caller passes.
 */
export function dataPages({
	workspaceSlug,
	isAdmin,
	practicesEnabled,
	practices = [],
	managedPractices = [],
	places = [],
}: DataPageInputs): DataPage[] {
	const params = { workspaceSlug };
	const pages: DataPage[] = [];
	if (practicesEnabled) {
		for (const practice of practices) {
			pages.push({
				kind: "data-page",
				id: `practice:${workspaceSlug}:${practice.key}`,
				label: practice.name,
				group: "Practices",
				keywords: ["practice"],
				link: linkOptions({
					to: "/w/$workspaceSlug/learning/resources/$key",
					params: { workspaceSlug, key: practice.key },
				}),
			});
		}
	}
	for (const { id, name, tool, filter } of places) {
		pages.push({
			kind: "data-page",
			id: `${filter}:${workspaceSlug}:${id}`,
			label: name,
			group: PLACE_GROUPS[filter],
			keywords: [filter, "work"],
			link: linkOptions({
				to: "/w/$workspaceSlug/work",
				params,
				search: {
					view: "workspace",
					tool: [tool],
					...(filter === "repository" ? { repository: [id] } : { project: [id] }),
				},
			}),
		});
	}
	if (!isAdmin) {
		return pages;
	}
	for (const { key, name } of managedPractices) {
		pages.push({
			kind: "data-page",
			id: `practice-page:${workspaceSlug}:${key}`,
			label: name,
			group: "Learning resources",
			keywords: ["practice", "setup", "edit"],
			link: linkOptions({
				to: "/w/$workspaceSlug/admin/learning/resources/$key",
				params: { ...params, key },
			}),
		});
	}
	return pages;
}

/** The members page's own limit on its search. */
const MEMBER_SEARCH_MAX_LENGTH = 200;

/**
 * The members page searched for the typed words. The server pages the members, so the palette holds
 * no list of them to filter: an admin finds a member through the page's own search.
 */
export function memberSearchPage(workspaceSlug: string, query: string): DataPage {
	const words = query.trim().slice(0, MEMBER_SEARCH_MAX_LENGTH);
	return {
		kind: "data-page",
		id: "member-search",
		label: `Search members for “${words}”`,
		group: "Members",
		keywords: [],
		link: linkOptions({
			to: "/w/$workspaceSlug/admin/members",
			params: { workspaceSlug },
			search: { q: words },
		}),
	};
}
