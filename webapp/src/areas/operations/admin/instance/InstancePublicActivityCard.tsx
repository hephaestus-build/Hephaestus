import { Globe } from "lucide-react";
import { useId } from "react";

import type { PanelState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Skeleton } from "@/components/ui/skeleton";
import { Switch } from "@/components/ui/switch";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import { ServerDefault } from "./ServerDefault";

export type InstancePublicActivityState = PanelState<{
	allowed: boolean;
	defaultAllowed: boolean;
	/** No admin saved a choice, so the default of the server applies. */
	usesDefault: boolean;
	pending: boolean;
	/** Set when the latest read failed, so `allowed` is the last known setting. */
	refreshFailure?: RefreshFailure;
}>;

export interface InstancePublicActivityCardProps {
	state: InstancePublicActivityState;
	/** Null removes the saved choice. */
	onAllowedChange: (allowed: boolean | null) => void;
}

/** Whether any workspace of the instance may publish its activity page. */
export function InstancePublicActivityCard({
	state,
	onAllowedChange,
}: InstancePublicActivityCardProps) {
	const id = useId();
	const headingId = useId();
	const retryRef = useFocusOnLeave(headingId);
	return (
		<Card>
			<CardHeader>
				<CardTitle>
					<h2
						className="flex items-center gap-2"
						id={headingId}
						tabIndex={state.status === "ready" ? -1 : undefined}
					>
						<Globe className="size-4 text-muted-foreground" aria-hidden />
						Public activity pages
					</h2>
				</CardTitle>
				<CardDescription>
					A public activity page shows who contributes to a workspace’s public repositories, with no
					sign-in. Each workspace turns its own page on. Turn this off to stop every public page at
					once.
				</CardDescription>
			</CardHeader>
			<CardContent>
				{state.status === "loading" && <Skeleton className="h-10 rounded-lg" />}
				{state.status === "error" && (
					<QueryErrorAlert
						error={state.error}
						title="We could not load the public activity setting"
						retrySubject="public activity setting"
						onRetry={state.onRetry}
						pending={state.pending}
						retryRef={retryRef}
					/>
				)}
				{state.status === "ready" && (
					<div className="flex flex-col gap-3">
						{state.refreshFailure !== undefined && (
							<QueryErrorAlert
								title="This setting may be out of date"
								retrySubject="public activity setting"
								{...state.refreshFailure}
							/>
						)}
						<Field orientation="horizontal">
							<FieldContent>
								<FieldLabel>Allow public activity pages</FieldLabel>
								<FieldDescription>
									{state.allowed
										? "On. Workspaces can publish their page."
										: "Off. No workspace can publish a page."}
								</FieldDescription>
							</FieldContent>
							<Switch
								id={id}
								checked={state.allowed}
								// The switch shows the saved value, so it refuses the change and asks for it instead.
								onCheckedChange={(next, details) => {
									details.cancel();
									onAllowedChange(next);
								}}
								pending={state.pending}
								data-agent-confirm="Allows or stops public activity pages for every workspace."
							/>
						</Field>
						<ServerDefault
							defaultOn={state.defaultAllowed}
							inUse={state.usesDefault}
							pending={state.pending}
							subject="public activity pages"
							onUse={() => onAllowedChange(null)}
						/>
					</div>
				)}
			</CardContent>
		</Card>
	);
}
