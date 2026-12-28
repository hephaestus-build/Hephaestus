import {
	defineTool,
	createBashToolDefinition,
	createFindToolDefinition,
	createGrepToolDefinition,
	createLsToolDefinition,
	createReadToolDefinition,
	type ToolDefinition,
} from "@earendil-works/pi-coding-agent";
import { TOOL_SPAWN_HOOK } from "./pi-agent-sandbox.ts";

export function reviewTools(folder: string): ToolDefinition[] {
	return [
		defineTool(createReadToolDefinition(folder)),
		defineTool(createGrepToolDefinition(folder)),
		defineTool(createFindToolDefinition(folder)),
		defineTool(createLsToolDefinition(folder)),
		defineTool(
			createBashToolDefinition(folder, {
				exposeSessionEnvironment: false,
				spawnHook: TOOL_SPAWN_HOOK,
			}),
		),
	];
}
