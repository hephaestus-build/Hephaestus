import { useState } from "react";

import type { InstanceLlmSettings, UpdateInstanceLlmSettingsRequest } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import { Textarea } from "@/components/ui/textarea";

const DESCRIPTION = "Instance-wide rules that apply to every workspace.";

export interface InstanceLlmSettingsCardProps {
	settings?: InstanceLlmSettings;
	isLoading: boolean;
	pending: boolean;
	onSave: (body: UpdateInstanceLlmSettingsRequest) => void;
}

/**
 * The form is mounted only once its settings exist, so its fields seed from them directly. An effect
 * copying settings into state would re-run on a background refetch and overwrite an unsaved edit.
 */
export function InstanceLlmSettingsCard({
	settings,
	isLoading,
	pending,
	onSave,
}: InstanceLlmSettingsCardProps) {
	if (isLoading || !settings) {
		// The form's own shape, so the card does not grow when the settings arrive.
		return (
			<Card aria-busy="true">
				<CardHeader>
					<CardTitle>Settings</CardTitle>
					<CardDescription>{DESCRIPTION}</CardDescription>
				</CardHeader>
				<CardContent className="space-y-4">
					<div className="space-y-2">
						<Skeleton className="h-4 w-40" />
						<Skeleton className="h-24 w-full" />
						<Skeleton className="h-4 w-3/4" />
					</div>
					<div className="flex items-start justify-between gap-4">
						<div className="w-full space-y-2">
							<Skeleton className="h-4 w-56" />
							<Skeleton className="h-4 w-full" />
						</div>
						<Skeleton className="h-5 w-9 shrink-0 rounded-full" />
					</div>
					<div className="flex justify-end">
						<Skeleton className="h-7 w-24" />
					</div>
				</CardContent>
			</Card>
		);
	}

	return <InstanceLlmSettingsForm settings={settings} pending={pending} onSave={onSave} />;
}

interface InstanceLlmSettingsFormProps {
	settings: InstanceLlmSettings;
	pending: boolean;
	onSave: (body: UpdateInstanceLlmSettingsRequest) => void;
}

function InstanceLlmSettingsForm({ settings, pending, onSave }: InstanceLlmSettingsFormProps) {
	const [allowedHosts, setAllowedHosts] = useState(settings.allowedEgressHosts ?? "");
	const [allowWorkspaceConnections, setAllowWorkspaceConnections] = useState(
		settings.allowWorkspaceConnections,
	);

	// Compared trimmed, because that is the form the payload is sent in.
	const savedHosts = (settings.allowedEgressHosts ?? "").trim();
	const dirty =
		allowedHosts.trim() !== savedHosts ||
		allowWorkspaceConnections !== settings.allowWorkspaceConnections;

	return (
		<Card>
			<CardHeader>
				<CardTitle>Settings</CardTitle>
				<CardDescription>{DESCRIPTION}</CardDescription>
			</CardHeader>
			<CardContent className="space-y-4">
				<Field>
					<FieldLabel htmlFor="llm-settings-allowed-hosts">Allowed provider hosts</FieldLabel>
					<Textarea
						id="llm-settings-allowed-hosts"
						value={allowedHosts}
						onChange={(e) => setAllowedHosts(e.target.value)}
						placeholder="api.openai.com&#10;llm.example.com"
						rows={4}
					/>
					<FieldDescription>
						Enter one host per line, or separate hosts with commas. Leave blank to allow any public
						host.
					</FieldDescription>
				</Field>

				<Field orientation="horizontal">
					<FieldContent>
						<FieldLabel htmlFor="llm-settings-allow-own-provider">
							Let workspaces add providers and models
						</FieldLabel>
						<FieldDescription>
							Applies to new provider connections and new models. Existing providers and models
							remain manageable and are billed to the account that owns their credential.
						</FieldDescription>
					</FieldContent>
					<Switch
						id="llm-settings-allow-own-provider"
						checked={allowWorkspaceConnections}
						onCheckedChange={setAllowWorkspaceConnections}
					/>
				</Field>

				<div className="flex justify-end">
					<Button
						size="sm"
						disabled={!dirty || pending}
						onClick={() =>
							onSave({
								allowedEgressHosts: allowedHosts.trim(),
								allowWorkspaceConnections,
							})
						}
					>
						Save settings
					</Button>
				</div>
			</CardContent>
		</Card>
	);
}
