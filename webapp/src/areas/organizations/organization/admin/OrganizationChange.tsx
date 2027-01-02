import { useState, useId } from "react";
import type { ChangeOrganizationRequest, OrganizationView, Target } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import {
	Select,
	SelectContent,
	SelectTrigger,
	SelectValue,
	requireSelection,
} from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { Textarea } from "@/components/ui/textarea";
import type { PanelState } from "@/lib/panel-state";

export const changeLabels = {
	RENAME: "Rename",
	CHANGE_HOST: "Change address",
	SUSPEND: "Suspend",
	RESUME: "Resume",
	REQUEST_ERASURE: "Schedule erasure",
	CANCEL_ERASURE: "Cancel erasure",
	EMERGENCY: "Emergency access",
};
export type OrganizationChangeKind = ChangeOrganizationRequest["action"] | "EMERGENCY";
const consequences = {
	RENAME: "The address stays the same.",
	CHANGE_HOST:
		"Everyone is signed out. Passkeys and recovery codes belong to the old address, so they are removed. People sign in with another method at the new address and add a passkey again.",
	SUSPEND: "Work stops in this organization. You can resume it later.",
	RESUME: "People can use the organization again.",
	REQUEST_ERASURE: "After 30 days, erasure is permanent. You can cancel before then.",
	CANCEL_ERASURE: "The organization stays suspended until you resume it.",
	EMERGENCY:
		"You will have workspace admin access for one hour. The organization’s admins can see who requested access, when and why.",
};
export interface OrganizationChangeProps {
	organization: OrganizationView;
	action: OrganizationChangeKind;
	pending: boolean;
	error?: string;
	onCancel: () => void;
	onChange: (body: ChangeOrganizationRequest) => void;
	onStart: (workspaceId: number, reason: string) => void;
	teams: PanelState<{ workspaces: Target[] }>;
}

export function OrganizationChange({
	organization,
	action,
	pending,
	error,
	onCancel,
	onChange,
	onStart,
	teams,
}: OrganizationChangeProps) {
	const label = useId();
	const [name, setName] = useState(organization.name);
	const [host, setHost] = useState(organization.host);
	const [reason, setReason] = useState("");
	const [chosen, setChosen] = useState("");
	const team =
		teams.status === "ready" ? teams.workspaces.find((w) => String(w.id) === chosen) : undefined;
	const emergency = action === "EMERGENCY";
	const rename = action === "RENAME";
	const move = action === "CHANGE_HOST";
	const newHost = host.trim().toLowerCase();
	const blocked =
		(emergency && (!team || !reason.trim())) ||
		(rename && (!name.trim() || name.trim() === organization.name)) ||
		(move && (!newHost || newHost === organization.host));
	return (
		<form
			data-agent-hidden
			className="grid gap-4"
			onSubmit={(event) => {
				event.preventDefault();
				if (pending || blocked) {
					return;
				}
				if (action === "EMERGENCY") {
					if (team) {
						onStart(team.id, reason.trim());
					}
				} else {
					onChange({
						version: organization.version,
						action,
						...(rename ? { name: name.trim() } : {}),
						...(move ? { host: newHost } : {}),
					});
				}
			}}
		>
			<div className="space-y-1">
				<h3 className="font-medium">
					{changeLabels[action]} · {organization.name}
				</h3>
				<p className="text-sm break-all text-muted-foreground">{organization.host}</p>
				<p className="text-sm">{consequences[action]}</p>
			</div>
			{rename && (
				<Field>
					<FieldLabel>Name</FieldLabel>
					<Input
						autoComplete="off"
						maxLength={255}
						required
						value={name}
						onChange={(event) => setName(event.target.value)}
					/>
				</Field>
			)}
			{move && (
				<Field>
					<FieldLabel>New host name</FieldLabel>
					<Input
						autoComplete="off"
						maxLength={253}
						required
						value={host}
						onChange={(event) => setHost(event.target.value)}
					/>
					<FieldDescription>
						Before you change it, point the domain to this installation and add its callback address
						at each sign-in method.
					</FieldDescription>
				</Field>
			)}
			{emergency && (
				<>
					{teams.status === "loading" && <Skeleton className="h-10" />}
					{teams.status === "error" && (
						<QueryErrorAlert title="We could not load workspaces" {...teams} />
					)}
					{teams.status === "ready" &&
						(teams.workspaces.length === 0 ? (
							<p className="text-sm">This organization has no team workspaces.</p>
						) : (
							<>
								<Field>
									<FieldLabel id={label}>Workspace</FieldLabel>
									<Select
										items={teams.workspaces.map((w) => ({
											label: `${w.name} · ${w.slug}`,
											value: String(w.id),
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
										onChange={(e) => setReason(e.target.value)}
									/>
								</Field>
							</>
						))}
				</>
			)}
			{error !== undefined && error.length > 0 && (
				<p role="alert" className="text-sm text-destructive">
					{error}
				</p>
			)}
			<div className="flex flex-wrap gap-2">
				<Button
					type="submit"
					disabled={blocked}
					pending={pending}
					variant={
						action === "SUSPEND" || action === "REQUEST_ERASURE" || move ? "destructive" : "default"
					}
				>
					{emergency ? "Start emergency access" : changeLabels[action]}
				</Button>
				<Button type="button" disabled={pending} variant="outline" onClick={onCancel}>
					Cancel
				</Button>
			</div>
		</form>
	);
}
