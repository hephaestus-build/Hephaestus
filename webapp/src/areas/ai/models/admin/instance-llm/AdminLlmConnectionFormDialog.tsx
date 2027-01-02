import { useEffect, useRef, useState } from "react";
import type { FieldErrors } from "@/areas/ai/models/forms/llm-form-fields";

import type {
	CreateLlmConnectionRequest,
	LlmConnection,
	LlmProbeResult,
	UpdateLlmConnectionRequest,
} from "@/api/types.gen";
import type { LlmConnectionFormField } from "@/areas/ai/models/forms/llm-connection-validation";
import type { LlmApiProtocol, LlmAuthMode } from "@/areas/ai/models/forms/llm-provider-type";
import { Alert, AlertDescription, AlertRegion } from "@/components/ui/alert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogBody,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogForm,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import { hasText } from "@/lib/text";

import {
	connectionCreateBodyOf,
	connectionUpdateBodyOf,
} from "@/areas/ai/models/admin/llm/llm-connection-request";
import {
	connectionFieldsValueOf,
	LlmConnectionFields,
	type LlmConnectionFieldsValue,
	validateConnectionFields,
} from "@/areas/ai/models/admin/llm/LlmConnectionFields";

export interface AdminLlmConnectionFormDialogProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	editing: LlmConnection | null;
	pending: boolean;
	onCreate: (body: CreateLlmConnectionRequest) => void;
	onUpdate: (id: number, body: UpdateLlmConnectionRequest) => void;
	onProbe: (
		request: {
			apiProtocol: LlmApiProtocol;
			baseUrl: string;
			apiKey?: string;
			authMode?: LlmAuthMode;
		},
		callbacks: { onSuccess: (result: LlmProbeResult) => void; onError: (message: string) => void },
	) => void;
	onProbeSaved: (
		id: number,
		callbacks: { onSuccess: (result: LlmProbeResult) => void; onError: (message: string) => void },
	) => void;
	onProbed?: (models: string[]) => void;
}

export function AdminLlmConnectionFormDialog({
	open,
	onOpenChange,
	editing,
	...contentProps
}: AdminLlmConnectionFormDialogProps) {
	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			{open && (
				<AdminLlmConnectionFormDialogContent
					key={editing?.id ?? "new"}
					editing={editing}
					onOpenChange={onOpenChange}
					{...contentProps}
				/>
			)}
		</Dialog>
	);
}

/** The display name is deliberately not compared: naming a connection after testing it must not
 * discard the result. */
function probeInputsDiffer(a: LlmConnectionFieldsValue, b: LlmConnectionFieldsValue): boolean {
	return (
		a.baseUrl !== b.baseUrl ||
		a.apiProtocol !== b.apiProtocol ||
		a.authMode !== b.authMode ||
		a.apiKey !== b.apiKey ||
		a.clearApiKey !== b.clearApiKey
	);
}

type AdminLlmConnectionFormDialogContentProps = Omit<AdminLlmConnectionFormDialogProps, "open">;

function AdminLlmConnectionFormDialogContent({
	onOpenChange,
	editing,
	pending,
	onCreate,
	onUpdate,
	onProbe,
	onProbeSaved,
	onProbed,
}: AdminLlmConnectionFormDialogContentProps) {
	const isEdit = editing !== null;
	const submitLabel = isEdit ? "Save changes" : "Add provider";
	const [fields, setFields] = useState<LlmConnectionFieldsValue>(() =>
		connectionFieldsValueOf(editing),
	);
	const [probe, setProbe] = useState<
		| { status: "idle" | "pending" }
		| { status: "success"; result: LlmProbeResult }
		| { status: "error"; message: string }
	>({ status: "idle" });
	const [errors, setErrors] = useState<FieldErrors<LlmConnectionFormField>>({});
	// Invalidates an in-flight probe whose inputs have since changed, so a slow answer about the old
	// endpoint cannot land as if it were about the new one.
	const probeGeneration = useRef(0);
	// A probe answer arriving after the dialog closed must not reach `onProbed`.
	const isMounted = useRef(true);
	useEffect(() => {
		isMounted.current = true;
		return () => {
			isMounted.current = false;
		};
	}, []);

	const { apiProtocol } = fields;
	const clearProbe = () => {
		probeGeneration.current += 1;
		setProbe({ status: "idle" });
		onProbed?.([]);
	};

	const handleFieldsChange = (next: LlmConnectionFieldsValue) => {
		if (probeInputsDiffer(fields, next)) {
			clearProbe();
		}
		setFields(next);
	};

	const handleTest = () => {
		const generation = probeGeneration.current + 1;
		probeGeneration.current = generation;
		setProbe({ status: "pending" });
		onProbed?.([]);
		const callbacks = {
			onSuccess: (result: LlmProbeResult) => {
				if (probeGeneration.current !== generation || !isMounted.current) {
					return;
				}
				setProbe({ status: "success", result });
				if (result.reachable) {
					onProbed?.(result.models);
				}
			},
			onError: (message: string) => {
				if (probeGeneration.current === generation && isMounted.current) {
					setProbe({ status: "error", message });
				}
			},
		};
		if (editing && !fields.apiKey.trim() && !fields.clearApiKey) {
			onProbeSaved(editing.id, callbacks);
			return;
		}
		onProbe(
			{
				apiProtocol,
				baseUrl: fields.baseUrl.trim(),
				apiKey: fields.apiKey.trim() || undefined,
				authMode: fields.authMode,
			},
			callbacks,
		);
	};

	const handleSubmit = (event: React.SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		const found = validateConnectionFields(fields, isEdit);
		setErrors(found);
		if (Object.keys(found).length > 0) {
			return;
		}

		if (editing) {
			onUpdate(editing.id, connectionUpdateBodyOf(fields, editing));
			return;
		}
		onCreate(connectionCreateBodyOf(fields));
	};

	const probeResult = probe.status === "success" ? probe.result : null;
	let failure = probe.status === "error" ? probe.message : null;
	if (probeResult !== null && !probeResult.reachable) {
		failure = probeResult.message ?? "The provider did not answer.";
	}

	let testLabel = "Test and fetch models";
	if (probe.status === "pending") {
		testLabel = "Testing…";
	} else if (isEdit && !fields.apiKey.trim() && !fields.clearApiKey) {
		testLabel = "Test saved connection";
	} else if (isEdit) {
		testLabel = "Test changes";
	}

	return (
		<DialogContent className="sm:max-w-lg">
			<DialogForm onSubmit={handleSubmit}>
				<DialogHeader>
					<DialogTitle>{isEdit ? "Edit provider" : "Add provider"}</DialogTitle>
					<DialogDescription>
						{isEdit
							? "Test your changes before you save them."
							: "New providers start inactive. Add a model and its price before you activate the provider."}
					</DialogDescription>
				</DialogHeader>

				{/* This form outgrows a 320 px viewport in both directions, so only the body scrolls. */}
				<DialogBody className="space-y-4 py-1">
					<LlmConnectionFields
						value={fields}
						onChange={handleFieldsChange}
						errors={errors}
						isEdit={isEdit}
						hasApiKey={Boolean(editing?.hasApiKey)}
						apiKeyLast4={editing?.apiKeyLast4}
					/>

					<div>
						<Button
							type="button"
							variant="outline"
							size="sm"
							pending={probe.status === "pending"}
							disabled={!fields.baseUrl.trim()}
							onClick={handleTest}
						>
							{testLabel}
						</Button>
						{/* Polite: the result answers the button the admin just pressed, and must not cut across
						    what is being read. */}
						<AlertRegion className="not-empty:mt-2">
							<ProbeFound probeResult={probeResult} />
							{hasText(failure) && (
								<Alert variant="warning">
									<AlertDescription>
										We could not fetch the model list. {failure} You can still save the provider and
										enter a model ID.
									</AlertDescription>
								</Alert>
							)}
						</AlertRegion>
					</div>
				</DialogBody>

				<DialogFooter>
					<Button type="button" variant="outline" onClick={() => onOpenChange(false)}>
						Cancel
					</Button>
					<Button pending={pending} type="submit">
						{pending ? "Saving…" : submitLabel}
					</Button>
				</DialogFooter>
			</DialogForm>
		</DialogContent>
	);
}

interface ProbeFoundProps {
	probeResult: LlmProbeResult | null;
}

function ProbeFound({ probeResult }: ProbeFoundProps) {
	if (probeResult?.reachable === true) {
		return (
			<Alert variant="success">
				<AlertDescription>
					Reachable. Found {probeResult.models.length} model
					{probeResult.models.length === 1 ? "" : "s"}.
					{probeResult.models.length > 0 && (
						<div className="mt-1.5 flex flex-wrap gap-1">
							{probeResult.models.slice(0, 12).map((modelId) => (
								<Badge key={modelId} variant="outline" size="xs" className="font-mono">
									{modelId}
								</Badge>
							))}
						</div>
					)}
				</AlertDescription>
			</Alert>
		);
	}
	return null;
}
