import { useQuery } from "@tanstack/react-query";

import {
	listGitHubRepositoriesOptions,
	listToolsOptions,
	listWorkspaceGitLabProjectsOptions,
} from "@/api/@tanstack/react-query.gen";
import { toolKey } from "@/areas/context/items/work-address";
import { byProvider } from "@/domain/integrations/registry";

/** A repository or a project whose work the reader can see. */
export interface Place {
	id: string;
	/** Its full path, because two can have one name. */
	name: string;
	/** The tool's key in the address of Work. */
	tool: string;
	/** The filter of Work that narrows to it, by the tool's own noun. */
	filter: "repository" | "project";
}

/** The repositories and projects that the reader can see, of the tools that the workspace shows them. */
export function usePlaces(workspaceSlug: string, { enabled }: { enabled: boolean }) {
	const path = { path: { workspaceSlug } };
	// A caller can stand outside the workspace layout, so this reads the tools that the reader can see itself.
	const tools = useQuery({ ...listToolsOptions(path), enabled, gcTime: 0 });
	// The key of the tool that offers each filter of Work, for the tools in this list only.
	const filterTools = new Map(
		(tools.data ?? []).flatMap(({ key }) =>
			(byProvider.get(key)?.workFilters ?? []).map((filter) => [filter, toolKey(key)] as const),
		),
	);
	const repositories = useQuery({
		...listGitHubRepositoriesOptions(path),
		enabled: enabled && filterTools.has("repository"),
	});
	const projects = useQuery({
		...listWorkspaceGitLabProjectsOptions(path),
		enabled: enabled && filterTools.has("project"),
	});
	const places: Place[] = [];
	const repositoryTool = filterTools.get("repository");
	if (repositoryTool !== undefined) {
		for (const { id, name, url } of repositories.data ?? []) {
			places.push({
				id,
				name: url === undefined ? name : new URL(url).pathname.slice(1),
				tool: repositoryTool,
				filter: "repository",
			});
		}
	}
	const projectTool = filterTools.get("project");
	if (projectTool !== undefined) {
		for (const { id, path: name } of projects.data ?? []) {
			places.push({ id, name, tool: projectTool, filter: "project" });
		}
	}
	const failed: Place["filter"][] = [
		...(repositories.isError ? (["repository"] as const) : []),
		...(projects.isError ? (["project"] as const) : []),
	];
	return {
		places,
		failed,
		loading: [tools, repositories, projects].some((query) => query.isLoading),
	};
}
