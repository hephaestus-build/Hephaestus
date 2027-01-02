import { listWorkflowsOptions } from "@/api/@tanstack/react-query.gen";
import {
	calibrationAdopt,
	calibrationSetting,
	calibrationEdit,
	calibrationWorkflow,
	calibrationOpen,
	calibrationResume,
	calibrationStop,
	workflowConversation,
	calibrationSteer,
} from "@/api/sdk.gen";
import type { WorkflowView } from "@/api/types.gen";

export function workflowListOptions(workspaceSlug: string) {
	return { ...listWorkflowsOptions({ path: { workspaceSlug } }), gcTime: 0, staleTime: 0 };
}

export async function readWorkflow(
	workspaceSlug: string,
	workflow: string,
	version: string | undefined,
	signal: AbortSignal,
) {
	const options = {
		path: { workspaceSlug },
		signal,
		throwOnError: true,
	} as const;
	const { data: view } = await calibrationWorkflow({ ...options, body: { workflow, version } });
	const { active } = view;
	if (active === undefined || active === view.version) {
		return { view, original: undefined };
	}
	const { data } = await calibrationWorkflow({ ...options, body: { workflow, version: active } });
	return { view, original: data.files["workflow.ts"] };
}

export async function turnOffAutomaticAdoption(workspaceSlug: string, view: WorkflowView) {
	const { data } = await calibrationSetting({
		path: { workspaceSlug },
		body: {
			workflow: view.workflow,
			revision: view.setting.revision,
			mode: "manual",
			cases: [],
			requireRepair: false,
		},
		throwOnError: true,
	});
	if (data.state !== "saved") {
		throw new Error("Conflict");
	}
}

export async function saveWorkflowDraft(workspaceSlug: string, view: WorkflowView, source: string) {
	const { data } = await calibrationEdit({
		path: { workspaceSlug },
		body: {
			workflow: view.workflow,
			op: "write",
			draftRevision: view.draftRevision,
			expectedVersion: view.draft ?? undefined,
			files: { ...view.files, "workflow.ts": source },
			practices: view.practices,
		},
		throwOnError: true,
	});
	if (data.state !== "saved") {
		throw new Error("Conflict");
	}
	return data.draft ?? undefined;
}

export async function adoptWorkflow(
	workspaceSlug: string,
	view: WorkflowView,
	version: string,
	runs: readonly string[],
) {
	const { data } = await calibrationAdopt({
		path: { workspaceSlug },
		body: {
			workflow: view.workflow,
			version,
			expectedActive: view.active ?? undefined,
			expectedSetting: view.setting.revision,
			practices: view.practices,
			// The request takes at most 64 runs.
			runs: runs.slice(0, 64),
		},
		throwOnError: true,
	});
	if (data.state !== "adopted") {
		throw new Error("Conflict");
	}
}

export async function workflowGuidance(
	workspaceSlug: string,
	workflow: string,
	id: string | undefined,
	kind: "open" | "stop" | "resume" | "say" | "refresh",
	text: string,
) {
	const path = { workspaceSlug };
	if (id === undefined) {
		const response = await calibrationOpen({
			path,
			body: { workflow, requestKey: crypto.randomUUID() },
			throwOnError: true,
		});
		return response.data;
	}
	const options = { path, body: { conversationId: id }, throwOnError: true } as const;
	if (kind === "stop") {
		const response = await calibrationStop(options);
		return response.data;
	}
	if (kind === "resume") {
		const response = await calibrationResume(options);
		return response.data;
	}
	if (kind === "say") {
		const response = await calibrationSteer({
			...options,
			body: { conversationId: id, text, requestKey: crypto.randomUUID() },
		});
		return response.data;
	}
	const response = await workflowConversation(options);
	return response.data;
}
