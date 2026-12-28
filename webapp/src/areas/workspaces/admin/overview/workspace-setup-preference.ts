export function workspaceSetupPreferenceKey(reader: string | undefined, workspaceSlug: string) {
	return reader === undefined ? undefined : `workspace-setup:${reader}:${workspaceSlug}`;
}
