import { getWorkspaceSetupOptions } from "@/api/@tanstack/react-query.gen";

export const workspaceSetup = (workspaceSlug: string) =>
	getWorkspaceSetupOptions({ path: { workspaceSlug } });
