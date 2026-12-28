import {
	defineTool,
	createBashToolDefinition,
	createFindToolDefinition,
	createGrepToolDefinition,
	createLsToolDefinition,
	createReadToolDefinition,
	type ToolDefinition,
} from "@earendil-works/pi-coding-agent";
import { COMMAND_TIMEOUT_SECONDS, commandSeconds, TOOL_SPAWN_HOOK } from "./pi-agent-sandbox.ts";

export function reviewTools(folder: string): ToolDefinition[] {
	const bash = createBashToolDefinition(folder, {
		exposeSessionEnvironment: false,
		spawnHook: TOOL_SPAWN_HOOK,
	});
	return [
		defineTool(createReadToolDefinition(folder)),
		defineTool(createGrepToolDefinition(folder)),
		defineTool(createFindToolDefinition(folder)),
		defineTool(createLsToolDefinition(folder)),
		defineTool({
			...bash,
			description: `${bash.description} A command runs at most ${COMMAND_TIMEOUT_SECONDS} seconds.`,
			execute: async (id, params, signal, onUpdate, ctx) =>
				bash.execute(
					id,
					{ ...params, timeout: commandSeconds(params.timeout) },
					signal,
					onUpdate,
					ctx,
				),
		}),
	];
}
