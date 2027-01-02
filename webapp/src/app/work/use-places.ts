import { useQuery } from "@tanstack/react-query";
import { workspaceRepositories } from "@/modules/context/integrations/github/people/github-people-cache";
import { workspaceProjects } from "@/modules/context/integrations/gitlab/people/gitlab-people-cache";
import { workspaceToolsOptions } from "@/modules/context/queries/work/work-cache";

import { byProvider } from "@/domain/integrations/registry";
import { toolKey } from "@/modules/context/queries/work/work-address";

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
	// A caller can stand outside the workspace layout, so this reads the tools that the reader can see itself.
	const tools = useQuery({ ...workspaceToolsOptions(workspaceSlug), enabled, gcTime: 0 });
	// The key of the tool that offers each filter of Work, for the tools in this list only.
	const filterTools = new Map(
		(tools.data ?? []).flatMap(({ key }) =>
			(byProvider.get(key)?.workFilters ?? []).map((filter) => [filter, toolKey(key)] as const),
		),
	);
	const repositories = useQuery({
		...workspaceRepositories(workspaceSlug),
		enabled: enabled && filterTools.has("repository"),
	});
	const projects = useQuery({
		...workspaceProjects(workspaceSlug),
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
