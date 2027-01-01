import { type LinkOptions, linkOptions } from "@tanstack/react-router";
import type { ReactElement } from "react";
import type { Command } from "@/app/shell/commands/command-list";
import {
	type DetailStackEntry,
	detailSearch,
} from "@/components/patterns/details/drawer/detail-stack";
import { OPENS_PRACTICE_PROFILE } from "@/lib/agent-confirm";

/**
 * The headings of the pages that workspace data names, in this order, after the command list's own.
 */
export const DATA_PAGE_GROUPS = [
	"My reviews",
	"Practices",
	"Repositories",
	"Projects",
	"Practice settings",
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

interface PracticeDestination {
	name: string;
	level: DetailStackEntry;
}

/** A repository or a project whose work the reader can see. */
export interface PlaceDestination {
	id: string;
	/** Its full path, because two can have one name. */
	name: string;
	/** The tool's key in the address of Work. */
	tool: string;
	/** The filter of Work that narrows to it, by the tool's own noun. */
	filter: "repository" | "project";
}

export interface DataPageInputs {
	workspaceSlug: string;
	/** At least an admin of the workspace. */
	isAdmin: boolean;
	practicesEnabled: boolean;
	/** The person's own practices, as their practice profile reads them. */
	practices?: readonly PracticeDestination[];
	/** Every practice of the workspace, as Practice setup reads it. Only an admin can read it. */
	practiceSettings?: readonly PracticeDestination[];
	places?: readonly PlaceDestination[];
}

const PLACE_GROUPS = {
	repository: "Repositories",
	project: "Projects",
} satisfies Record<PlaceDestination["filter"], (typeof DATA_PAGE_GROUPS)[number]>;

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
	practiceSettings = [],
	places = [],
}: DataPageInputs): DataPage[] {
	const params = { workspaceSlug };
	const pages: DataPage[] = [];
	if (practicesEnabled) {
		for (const practice of practices) {
			pages.push({
				kind: "data-page",
				id: `practice:${workspaceSlug}:${practice.level.id}`,
				label: practice.name,
				group: "Practices",
				keywords: ["practice"],
				link: linkOptions({
					to: "/w/$workspaceSlug/practices",
					params,
					search: { view: "yours", ...detailSearch(practice.level) },
				}),
				loadWrites: OPENS_PRACTICE_PROFILE,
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
	for (const practice of practiceSettings) {
		pages.push({
			kind: "data-page",
			id: `practice-settings:${workspaceSlug}:${practice.level.id}`,
			label: practice.name,
			group: "Practice settings",
			keywords: ["practice", "setup", "edit"],
			link: linkOptions({
				to: "/w/$workspaceSlug/admin/practices",
				params,
				search: detailSearch(practice.level),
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
