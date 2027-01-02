import { useId, useState } from "react";

import type { OrganizationView, Target } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Field, FieldLabel } from "@/components/ui/field";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { Textarea } from "@/components/ui/textarea";
import type { PanelState } from "@/lib/panel-state";

export interface StartEmergencyAccessProps {
	organization: Pick<OrganizationView, "name" | "host">;
	workspaces: PanelState<{ workspaces: Target[] }>;
	pending: boolean;
	/** Why the last try did not start the access. */
	error?: string;
	onStart: (workspaceId: number, reason: string) => void;
	onCancel: () => void;
}

/** Asks for the workspace and the reason before an admin of the server opens it for one hour. */
export function StartEmergencyAccess({
	organization,
	workspaces,
	pending,
	error,
	onStart,
	onCancel,
}: StartEmergencyAccessProps) {
	const label = useId();
	const [chosen, setChosen] = useState("");
	const [reason, setReason] = useState("");
	const workspace =
		workspaces.status === "ready"
			? workspaces.workspaces.find(({ id }) => String(id) === chosen)
			: undefined;
	return (
		<form
			data-agent-hidden
			className="grid gap-4"
			onSubmit={(event) => {
				event.preventDefault();
				if (!pending && workspace && reason.trim()) {
					onStart(workspace.id, reason.trim());
				}
			}}
		>
			<div className="space-y-1">
				<h3 className="font-medium">Emergency access · {organization.name}</h3>
				<p className="text-sm break-all text-muted-foreground">{organization.host}</p>
				<p className="text-sm">
					You will have workspace admin access for one hour. The organization’s admins can see who
					requested access, when and why.
				</p>
			</div>
			{workspaces.status === "loading" && <Skeleton className="h-10" />}
			{workspaces.status === "error" && (
				<QueryErrorAlert title="We could not load workspaces" {...workspaces} />
			)}
			{workspaces.status === "ready" && workspaces.workspaces.length === 0 && (
				<p className="text-sm">This organization has no team workspaces.</p>
			)}
			{workspaces.status === "ready" && workspaces.workspaces.length > 0 && (
				<>
					<Field>
						<FieldLabel id={label}>Workspace</FieldLabel>
						<Select
							items={workspaces.workspaces.map(({ id, name, slug }) => ({
								label: `${name} · ${slug}`,
								value: String(id),
							}))}
							value={chosen || null}
							onValueChange={requireSelection(setChosen)}
						>
							<SelectTrigger aria-labelledby={label}>
								<SelectValue placeholder="Choose a workspace" />
							</SelectTrigger>
							<SelectContent aria-labelledby={label} />
						</Select>
					</Field>
					<Field>
						<FieldLabel>Reason for access</FieldLabel>
						<Textarea
							maxLength={500}
							required
							value={reason}
							onChange={(event) => setReason(event.target.value)}
						/>
					</Field>
				</>
			)}
			{error !== undefined && error.length > 0 && (
				<p role="alert" className="text-sm text-destructive">
					{error}
				</p>
			)}
			<div className="flex flex-wrap gap-2">
				<Button type="submit" disabled={!workspace || !reason.trim()} pending={pending}>
					Start emergency access
				</Button>
				<Button type="button" disabled={pending} variant="outline" onClick={onCancel}>
					Cancel
				</Button>
			</div>
		</form>
	);
}
