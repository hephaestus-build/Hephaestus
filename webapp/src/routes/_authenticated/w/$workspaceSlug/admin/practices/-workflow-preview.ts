import type {
	PracticeWorkflow,
	PracticeVersion,
	WorkflowPackage,
	WorkOption,
} from "@/api/types.gen";
import type { WorkflowSetup } from "@/areas/practices/admin/practices/WorkspacePracticeWorkflow";
import { definitionFor } from "@/components/patterns/status/status-def";
import { itemKindLabel } from "@/lib/item-kinds";
import { formatNumber } from "@/lib/numbers";
import { PRACTICE_DEFINITION_FIELDS } from "@/lib/practice-definition";

type Candidate = NonNullable<WorkflowSetup["candidate"]>;
interface Actions {
	onPublish: Extract<Candidate, { kind: "draft" }>["onPublish"];
	onUse: Extract<Candidate, { kind: "published" }>["onUse"];
	onSave: (
		edit: (
			| { instructions: string }
			| { workflow: { workflowVersionId: string; practiceKey: string } }
			| Parameters<WorkflowSetup["onImport"]>[0]
		) & { shared?: Parameters<WorkflowSetup["onImport"]>[1] },
	) => void;
}

function packageName(choice: WorkflowPackage) {
	const version = choice.version === undefined ? "" : ` ${formatNumber(choice.version)}`;
	return `${choice.name}${version} · ${choice.practiceKey}`;
}

export function versionTitle({ number, status, definition }: PracticeVersion) {
	if (definition?.script != null) {
		return `Version ${formatNumber(number)} · Practice script`;
	}
	const workflow = status?.workflow;
	const names = {
		STANDARD: "Standard",
		PACKAGE: "Workflow package",
		MANUAL: "Manual review",
		GUIDE: "Guide only",
	};
	const label =
		workflow &&
		(workflow.workflowPackage ? packageName(workflow.workflowPackage) : names[workflow.kind]);
	return `Version ${formatNumber(number)} · ${label ?? "Workflow unavailable"}`;
}

function replacedCheck(version?: PracticeVersion) {
	if (version?.definition?.script != null) {
		return "script";
	}
	return version?.status?.workflow.kind === "PACKAGE" ? "package" : undefined;
}

function blocked(version: PracticeVersion) {
	if (!version.status || version.status.removed) {
		return "This version is no longer available.";
	}
	return version.status.blockedReason;
}

export function workflowPreview(
	preview: PracticeWorkflow,
	actions: Actions,
	options: readonly WorkOption[] = [],
) {
	const { practiceSlug, expectedVersionId, current, candidate, previousUse, standardInstructions } =
		preview;
	const { onPublish, onUse, onSave } = actions;
	const workflow = current?.status?.workflow;
	const targets = preview.targets.map(
		({ practiceSlug: slug, expectedVersionId: expected, before, after, ...row }) => ({
			...row,
			pin: { practiceSlug: slug, expectedVersionId: expected, versionId: after?.id },
			before: before ? versionTitle(before) : "No version in use",
			after: after ? versionTitle(after) : "No change",
			blockedReason: row.blockedReason ?? (after ? blocked(after) : "No version is available."),
		}),
	);
	let change: Candidate | null = null;
	if (candidate?.status && candidate.status.state !== "IN_USE") {
		const summary = {
			title: versionTitle(candidate),
			differences: preview.changedFields.map(({ field, before, after }) => ({
				field:
					field === "WORKFLOW"
						? "Workflow"
						: (definitionFor(PRACTICE_DEFINITION_FIELDS, field, undefined)?.label ?? field),
				before: before ?? "None",
				after: after ?? "None",
			})),
			targets,
		};
		change =
			candidate.status.state === "DRAFT"
				? { ...summary, kind: "draft", onPublish }
				: { ...summary, kind: "published", onUse };
	}
	const previous = current &&
		previousUse?.status && {
			kind: "published" as const,
			title: versionTitle(previousUse),
			differences: [],
			targets: [
				{
					name: targets.find((t) => t.pin.practiceSlug === practiceSlug)?.name ?? practiceSlug,
					pin: { practiceSlug, expectedVersionId, versionId: previousUse.id },
					before: versionTitle(current),
					after: versionTitle(previousUse),
					needsExpectation: false,
					testState: previousUse.status.testState,
					blockedReason: blocked(previousUse),
				},
			],
			onUse,
		};
	const base = candidate ?? current;
	return {
		practiceSlug,
		current: current?.status
			? {
					title: versionTitle(current),
					testState: current.status.testState,
					blockedReason: blocked(current),
					description: [
						itemKindLabel(workflow?.itemKind, 1, options),
						workflow?.reason,
						workflow?.workflowPackage?.steps.join(" → "),
					]
						.filter(Boolean)
						.join(" · "),
				}
			: null,
		candidate: change,
		previous: previous ?? undefined,
		standard:
			standardInstructions === undefined
				? undefined
				: {
						replaces: replacedCheck(base),
						versionId: base?.id,
						instructions: standardInstructions,
						onSave: (instructions: string) => onSave({ instructions }),
					},
		shared: preview.targets
			.filter((row) => row.practiceSlug !== practiceSlug)
			.map((row) => ({
				practiceSlug: row.practiceSlug,
				expectedVersionId: row.expectedVersionId,
				name: row.name,
			})),
		choices: preview.choices
			.filter(
				(choice): choice is WorkflowPackage & { workflowVersionId: string } =>
					choice.workflowVersionId !== undefined,
			)
			.map((choice) => ({
				id: JSON.stringify([choice.workflowVersionId, choice.practiceKey]),
				title: packageName(choice),
				onSave: (shared) =>
					onSave({
						shared,
						workflow: {
							workflowVersionId: choice.workflowVersionId,
							practiceKey: choice.practiceKey,
						},
					}),
			})),
		onImport: (folder, shared) => onSave({ ...folder, shared }),
	} satisfies Omit<WorkflowSetup, "pending">;
}
