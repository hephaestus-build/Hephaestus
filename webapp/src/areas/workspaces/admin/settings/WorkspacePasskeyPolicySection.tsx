import { Section } from "@/components/patterns/page/Section";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";

import type { WorkspacePasskeyPolicy } from "@/api/types.gen";
import { Switch } from "@/components/ui/switch";
import type { PanelState } from "@/lib/panel-state";

export interface WorkspacePasskeyPolicySectionProps {
	state: PanelState<WorkspacePasskeyPolicy & { owner: boolean }>;
	pending?: boolean;
	saveError?: string;
	onChange: (required: boolean) => void;
}

export function WorkspacePasskeyPolicySection({
	state,
	pending = false,
	saveError,
	onChange,
}: WorkspacePasskeyPolicySectionProps) {
	return (
		<Section
			size="lg"
			title="Admin passkeys"
			aria-busy={state.status === "loading"}
			description="This policy applies to admins and owners when they open workspace administration."
		>
			{state.status === "loading" && <Skeleton className="h-10 w-full" />}
			{state.status === "error" && (
				<QueryErrorAlert
					error={state.error}
					title="We could not load the passkey policy"
					pending={state.pending}
					onRetry={state.onRetry}
					retrySubject="admin passkeys"
				/>
			)}
			{state.status === "ready" && (
				<PolicyControl policy={state} pending={pending} onChange={onChange} />
			)}
			{saveError !== undefined && saveError !== "" && (
				<p role="alert" className="text-sm text-destructive">
					{saveError}
				</p>
			)}
		</Section>
	);
}

function PolicyControl({
	policy,
	pending,
	onChange,
}: {
	policy: WorkspacePasskeyPolicy & { owner: boolean };
	pending: boolean;
	onChange: (required: boolean) => void;
}) {
	const { required, owner, assuranceEnforced, instanceRequired } = policy;
	const instanceEnforced = assuranceEnforced && instanceRequired;
	let description = "Verify your passkey in Your settings before you change this policy.";
	if (instanceEnforced) {
		description = "The instance requires passkeys for all workspaces.";
	} else if (!assuranceEnforced) {
		description =
			"This policy is saved, but extra authentication checks are disabled on this instance.";
	} else if (!owner) {
		description = "Only a workspace owner can change this policy.";
	}

	return (
		<Field orientation="horizontal">
			<FieldContent>
				<FieldLabel>Require admin passkeys</FieldLabel>
				<FieldDescription>{description}</FieldDescription>
			</FieldContent>
			<Switch
				pending={pending}
				checked={required || instanceEnforced}
				disabled={!owner || instanceEnforced}
				data-agent-confirm="Requires passkeys for the admins and owners of this workspace, or stops requiring them."
				// The switch shows the saved value, so it refuses the change and asks for it instead.
				onCheckedChange={(checked, details) => {
					details.cancel();
					onChange(checked);
				}}
			/>
		</Field>
	);
}
