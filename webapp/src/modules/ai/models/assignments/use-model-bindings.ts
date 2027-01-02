import { useQuery } from "@tanstack/react-query";
import {
	listModelAssignmentsOptions,
	workspaceGetLlmSettingsOptions,
} from "@/api/@tanstack/react-query.gen";

export function modelBindings(workspaceSlug: string) {
	return listModelAssignmentsOptions({ path: { workspaceSlug } });
}

export function workspaceModelSettings(workspaceSlug: string) {
	return workspaceGetLlmSettingsOptions({ path: { workspaceSlug } });
}

export function useModelBindings(workspaceSlug: string, enabled = true) {
	return useQuery({ ...modelBindings(workspaceSlug), enabled });
}
