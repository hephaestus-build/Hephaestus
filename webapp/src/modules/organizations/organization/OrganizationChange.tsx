import { useState } from "react";
import type { ChangeOrganizationRequest, OrganizationView } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";

export const changeLabels = {
	RENAME: "Rename",
	CHANGE_HOST: "Change address",
	SUSPEND: "Suspend",
	RESUME: "Resume",
	REQUEST_ERASURE: "Schedule erasure",
	CANCEL_ERASURE: "Cancel erasure",
};
export type OrganizationChangeKind = ChangeOrganizationRequest["action"];
const consequences = {
	RENAME: "The address stays the same.",
	CHANGE_HOST:
		"Everyone is signed out. Passkeys and recovery codes belong to the old address, so they are removed. People sign in with another method at the new address and add a passkey again.",
	SUSPEND: "Work stops in this organization. You can resume it later.",
	RESUME: "People can use the organization again.",
	REQUEST_ERASURE: "After 30 days, erasure is permanent. You can cancel before then.",
	CANCEL_ERASURE: "The organization stays suspended until you resume it.",
};
export interface OrganizationChangeProps {
	organization: OrganizationView;
	action: OrganizationChangeKind;
	pending: boolean;
	error?: string;
	onCancel: () => void;
	onChange: (body: ChangeOrganizationRequest) => void;
}

export function OrganizationChange({
	organization,
	action,
	pending,
	error,
	onCancel,
	onChange,
}: OrganizationChangeProps) {
	const [name, setName] = useState(organization.name);
	const [host, setHost] = useState(organization.host);
	const rename = action === "RENAME";
	const move = action === "CHANGE_HOST";
	const newHost = host.trim().toLowerCase();
	const blocked =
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
				onChange({
					version: organization.version,
					action,
					...(rename ? { name: name.trim() } : {}),
					...(move ? { host: newHost } : {}),
				});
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
					{changeLabels[action]}
				</Button>
				<Button type="button" disabled={pending} variant="outline" onClick={onCancel}>
					Cancel
				</Button>
			</div>
		</form>
	);
}
