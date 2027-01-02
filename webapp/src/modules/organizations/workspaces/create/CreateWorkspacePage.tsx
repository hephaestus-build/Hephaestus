import { Link } from "@tanstack/react-router";
import { InfoIcon } from "lucide-react";
import { useId, useState } from "react";

import { PageBackLink } from "@/components/patterns/details/PageBack";
import { StepIndicator } from "@/components/patterns/forms/StepIndicator";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";

import { workspaceDetailsSchema, type WorkspaceDetailsData } from "./schemas";
import { WorkspaceDetailsFields } from "./WorkspaceDetailsFields";

/** The steps that create a workspace. The first one is this page, the others belong to the workspace. */
export const CREATION_STEPS = ["Name", "Tools", "People"] as const;

export interface CreateWorkspacePageProps {
	onCreate: (details: WorkspaceDetailsData) => void;
	pending?: boolean;
	/** An instance admin must create the workspace if the reader cannot. */
	state: PanelState<{ adminOnly: boolean }>;
}

/** The first step: the name and the address. The workspace exists after it. */
export function CreateWorkspacePage({
	state,
	onCreate,
	pending = false,
}: CreateWorkspacePageProps) {
	const headingId = useId();
	const [displayName, setName] = useState("");
	const [address, setAddress] = useState({ workspaceSlug: "", slugManuallyEdited: false });
	const retryRef = useFocusOnLeave(headingId);
	const open = state.status === "ready" && !state.adminOnly;
	return (
		<PageLayout width="reading">
			<PageHeader
				headingId={headingId}
				back={<PageBackLink render={<Link to="/" />}>Back to app</PageBackLink>}
				title="Create workspace"
			/>
			{state.status === "loading" && (
				<div className="flex flex-col gap-4">
					<Skeleton className="h-6 w-56" />
					<Skeleton className="h-16 w-full" />
					<Skeleton className="h-16 w-full" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="Couldn’t check whether you can create a workspace"
					{...state}
					retryRef={retryRef}
				/>
			)}
			{state.status === "ready" && state.adminOnly && (
				<Alert>
					<InfoIcon aria-hidden />
					<AlertTitle>Only instance admins can create workspaces</AlertTitle>
					<AlertDescription>Ask an instance admin to create a workspace for you.</AlertDescription>
				</Alert>
			)}
			{open && (
				<>
					<StepIndicator steps={CREATION_STEPS} current={1} />
					<form
						className="flex flex-col gap-4"
						onSubmit={(event) => {
							event.preventDefault();
							const details = workspaceDetailsSchema.safeParse({
								displayName,
								workspaceSlug: address.workspaceSlug,
							});
							if (details.success && !pending) {
								onCreate(details.data);
							}
						}}
					>
						<WorkspaceDetailsFields
							state={{ displayName, ...address }}
							onName={setName}
							onSlug={(workspaceSlug, slugManuallyEdited) =>
								setAddress({ workspaceSlug, slugManuallyEdited })
							}
						/>
						<Button type="submit" pending={pending} className="self-start">
							{pending ? "Creating workspace…" : "Create workspace"}
						</Button>
					</form>
				</>
			)}
		</PageLayout>
	);
}
