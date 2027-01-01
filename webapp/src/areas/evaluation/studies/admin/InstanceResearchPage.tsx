import { type SubmitEvent, useId, useState } from "react";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { LoadingRegion } from "@/components/ui/loading-region";

import {
	lastDayBefore,
	type ResearchReleaseReceipt,
	utcDay,
} from "@/areas/evaluation/studies/lib/research-release";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Checkbox } from "@/components/ui/checkbox";
import { DateInput } from "@/components/ui/date-input";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
} from "@/components/ui/field";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { formatCalendarDate, formatUtcDayRange } from "@/lib/dates";
import { isProblemType, problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";

import {
	InstanceResearchDisclosureList,
	type InstanceResearchDisclosureListProps,
} from "./InstanceResearchDisclosureList";
import {
	InstanceResearchReservedDays,
	type InstanceResearchReservedDaysProps,
} from "./InstanceResearchReservedDays";

/** The research question this instance asks now, as the server reports it. */
export type ResearchProgramState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	/** No organization means the instance runs no research program; nothing new can be released. */
	| { status: "ready"; organization?: string; noticeVersion: string };

/**
 * Whether this instance asks for a recent passkey confirmation, as the server reports it. The server
 * still checks every request; this only says what to do before one.
 */
export type ResearchPasskeyState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	/** The instance turned additional confirmation off. */
	| { status: "notRequired" }
	| {
			status: "required";
			/** A passkey is registered and this browser can use it. */
			available: boolean;
			pending: boolean;
			error?: string;
			onConfirm: () => void;
	  };

export type ResearchWorkspacesState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| { status: "ready"; options: { id: string; label: string }[] };

/** The release form as entered: UTC calendar days, the last one included. */
export interface ResearchReleaseDraft {
	workspaceId: string;
	firstDay: string;
	lastDay: string;
	usePermittedThrough: string;
}

export type ResearchReleaseOutcome =
	| { kind: "receipt"; receipt: ResearchReleaseReceipt }
	/** The file downloaded, but its header could not be read here. */
	| { kind: "downloaded" };

export interface InstanceResearchPageProps {
	program: ResearchProgramState;
	workspaces: ResearchWorkspacesState;
	passkey: ResearchPasskeyState;
	release: {
		pending: boolean;
		/** A failed release. The server may still have recorded it; the open datasets say so. */
		error?: unknown;
		outcome?: ResearchReleaseOutcome;
		/** How many releases completed on this page; a new count starts an empty form. */
		completed: number;
		onRelease: (draft: ResearchReleaseDraft) => void;
	};
	disclosures: InstanceResearchDisclosureListProps;
	reservedDays: InstanceResearchReservedDaysProps;
}

export function InstanceResearchPage({
	program,
	workspaces,
	passkey,
	release,
	disclosures,
	reservedDays,
}: InstanceResearchPageProps) {
	return (
		<div className="space-y-6">
			<PasskeyCard passkey={passkey} />
			<ReleaseCard program={program} workspaces={workspaces} release={release} />
			<InstanceResearchDisclosureList {...disclosures} />
			<InstanceResearchReservedDays {...reservedDays} />
		</div>
	);
}

function PasskeyCard({ passkey }: { passkey: ResearchPasskeyState }) {
	let description: string;
	if (passkey.status === "required") {
		description =
			"Exports, checks and dataset updates need a recent passkey confirmation. Confirm before you start, and again if an action is refused.";
	} else if (passkey.status === "notRequired") {
		description =
			"Extra authentication checks are disabled on this instance, so exports, checks and dataset updates need no passkey confirmation. They still need your own instance admin access.";
	} else {
		description =
			"This instance may ask for a recent passkey confirmation before exports, checks and dataset updates.";
	}
	return (
		<Card>
			<CardHeader>
				<CardTitle>
					<h2>Passkey confirmation</h2>
				</CardTitle>
				<CardDescription>{description}</CardDescription>
			</CardHeader>
			{passkey.status === "loading" && (
				<CardContent>
					<LoadingRegion label="Loading your passkey status">
						<Skeleton className="h-9 w-48" />
					</LoadingRegion>
				</CardContent>
			)}
			{passkey.status === "error" && (
				<CardContent>
					<QueryErrorAlert
						error={passkey.error}
						title="We could not load your passkey status"
						pending={passkey.pending}
						onRetry={passkey.onRetry}
					/>
				</CardContent>
			)}
			{passkey.status === "required" && (
				<CardContent className="space-y-3">
					{passkey.available ? (
						<Button
							pending={passkey.pending}
							variant="outline"
							className="w-fit"
							onClick={passkey.onConfirm}
						>
							{passkey.pending ? "Confirming…" : "Confirm with passkey"}
						</Button>
					) : (
						<p className="text-sm text-muted-foreground">
							Use a browser that supports passkeys, with a passkey registered in your account
							settings. Without one, you cannot export, check or update datasets here.
						</p>
					)}
					{hasText(passkey.error) && (
						<Alert variant="destructive">
							<AlertDescription>{passkey.error}</AlertDescription>
						</Alert>
					)}
				</CardContent>
			)}
		</Card>
	);
}

function ReleaseError({ error }: { error: unknown }) {
	if (isProblemType(error, "research-window-overlap")) {
		return (
			<Alert variant="destructive">
				<AlertTitle>These days are already exported or reserved</AlertTitle>
				<AlertDescription>
					Choose other days for this workspace. Closing a dataset does not make its days available
					again. Check reserved days below to see which days are taken.
				</AlertDescription>
			</Alert>
		);
	}
	if (problemStatusOf(error) === 409) {
		return <QueryErrorAlert error={error} title="No dataset was exported" />;
	}
	if (isProblemType(error, "research-too-few-participants")) {
		return (
			<Alert variant="destructive">
				<AlertTitle>We could not export the dataset</AlertTitle>
				<AlertDescription>
					{problemDetailOf(
						error,
						"This dataset has too few participants to export. Nothing was exported.",
					)}{" "}
					Choose a longer window or another workspace.
				</AlertDescription>
			</Alert>
		);
	}
	return (
		<>
			<QueryErrorAlert error={error} title="The dataset was not delivered to this browser" />
			<p className="text-sm text-muted-foreground">
				The export may have been recorded before the download failed. Check open datasets before you
				export again. A recorded export appears there and can be closed.
			</p>
		</>
	);
}

function ReleaseCard({
	program,
	workspaces,
	release,
}: Pick<InstanceResearchPageProps, "program" | "workspaces" | "release">) {
	return (
		<Card>
			<CardHeader>
				<CardTitle>
					<h2>Export a dataset</h2>
				</CardTitle>
				<CardDescription>
					One workspace, one window of days, for the research organization the instance names.
				</CardDescription>
			</CardHeader>
			<CardContent className="flex flex-col gap-6">
				{program.status === "loading" && (
					<LoadingRegion label="Loading the research question">
						<div className="space-y-3">
							<Skeleton className="h-5 w-2/3" />
							<Skeleton className="h-40 w-full" />
						</div>
					</LoadingRegion>
				)}
				{program.status === "error" && (
					<QueryErrorAlert
						error={program.error}
						title="We could not load the research question"
						pending={program.pending}
						onRetry={program.onRetry}
					/>
				)}
				{program.status === "ready" && !hasText(program.organization) && (
					<Alert>
						<AlertTitle>This instance runs no research program</AlertTitle>
						<AlertDescription>
							You cannot export a new dataset. Datasets exported earlier stay open below until you
							close them.
						</AlertDescription>
					</Alert>
				)}
				{program.status === "ready" && hasText(program.organization) && (
					<>
						<DescriptionList variant="compact">
							<DescriptionListRow label="Research organization">
								{program.organization}
							</DescriptionListRow>
							<DescriptionListRow label="Notice version">
								{program.noticeVersion}
							</DescriptionListRow>
							<DescriptionListRow label="Purpose">
								Research participation, as the notice describes it
							</DescriptionListRow>
						</DescriptionList>
						<ReleaseDuties />
						{workspaces.status === "loading" && <Skeleton className="h-48 w-full" />}
						{workspaces.status === "error" && (
							<QueryErrorAlert
								error={workspaces.error}
								title="We could not load the workspaces"
								pending={workspaces.pending}
								onRetry={workspaces.onRetry}
							/>
						)}
						{workspaces.status === "ready" && (
							<ReleaseForm
								// Each completed release remounts the form, so a second dataset needs a new deliberate
								// entry. A failed one keeps the entry.
								key={release.completed}
								options={workspaces.options}
								release={release}
							/>
						)}
					</>
				)}
				{release.error !== undefined && <ReleaseError error={release.error} />}
				<AlertRegion>
					{release.outcome?.kind === "downloaded" && (
						<Alert>
							<AlertTitle>The file downloaded</AlertTitle>
							<AlertDescription>
								This page could not read the file’s header. The dataset is listed under open
								datasets.
							</AlertDescription>
						</Alert>
					)}
				</AlertRegion>
				{release.outcome?.kind === "receipt" && (
					<ReleaseReceipt receipt={release.outcome.receipt} />
				)}
			</CardContent>
		</Card>
	);
}

function ReleaseDuties() {
	return (
		<Alert variant="warning">
			<AlertTitle>What you export, and what you owe</AlertTitle>
			<AlertDescription>
				<ul className="mt-1 list-disc space-y-1 pl-4">
					<li>
						The file is pseudonymous personal data, not anonymous. Keys replace names, but dates and
						outcomes can still identify people.
					</li>
					<li>
						Each person in the file agreed to research use and has a Check or feedback in the
						selected days. You cannot pick people.
					</li>
					<li>
						It holds structured checks, problems and feedback states. It holds nothing that
						participants or models wrote, and no code, quotes or conversations. Its only text is the
						public criteria of practices shipped with Hephaestus, where a version matches them.
						Older checks say where their record is incomplete.
					</li>
					<li>
						You can export each day only once per workspace. Hephaestus does not keep the file. Give
						it only to the research team, store it where only they can reach it, and delete the
						browser download.
					</li>
					<li>
						Check open datasets before the team uses the data again, and close the dataset when
						every copy is deleted or anonymized.
					</li>
				</ul>
			</AlertDescription>
		</Alert>
	);
}

function ReleaseForm({
	options,
	release,
}: {
	options: { id: string; label: string }[];
	release: InstanceResearchPageProps["release"];
}) {
	const id = useId();
	const [draft, setDraft] = useState<ResearchReleaseDraft>({
		workspaceId: "",
		firstDay: "",
		lastDay: "",
		usePermittedThrough: "",
	});
	const [acknowledged, setAcknowledged] = useState(false);
	const [submitted, setSubmitted] = useState(false);
	const reversed =
		hasText(draft.firstDay) && hasText(draft.lastDay) && draft.lastDay < draft.firstDay;
	const missingWorkspace = submitted && !hasText(draft.workspaceId);
	const missingAcknowledgement = submitted && !acknowledged;

	function submit(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		setSubmitted(true);
		if (!hasText(draft.workspaceId) || !acknowledged || reversed) {
			return;
		}
		release.onRelease(draft);
	}

	return (
		<form onSubmit={submit}>
			<FieldGroup>
				<Field orientation="responsive" invalid={missingWorkspace}>
					<FieldLabel>Workspace</FieldLabel>
					<Select
						items={options.map((option) => ({ value: option.id, label: option.label }))}
						value={hasText(draft.workspaceId) ? draft.workspaceId : null}
						disabled={release.pending}
						onValueChange={(value) => setDraft({ ...draft, workspaceId: value ?? "" })}
					>
						<SelectTrigger className="w-full @md/field-group:w-56">
							<SelectValue placeholder="Select a workspace" />
						</SelectTrigger>
						<SelectContent aria-label="Workspace" />
					</Select>
					{missingWorkspace && <FieldError match>Choose a workspace.</FieldError>}
				</Field>
				<Field orientation="responsive">
					<FieldContent>
						<FieldLabel>First day (UTC)</FieldLabel>
					</FieldContent>
					<DateInput
						required
						disabled={release.pending}
						className="w-full @md/field-group:w-56"
						value={draft.firstDay || null}
						onValueChange={(value) => setDraft({ ...draft, firstDay: value ?? "" })}
					/>
				</Field>
				<Field orientation="responsive" invalid={reversed}>
					<FieldContent>
						<FieldLabel>Last day (UTC)</FieldLabel>
						<FieldDescription>Included. The window can span up to 400 days.</FieldDescription>
						{reversed && (
							<FieldError match>The last day cannot come before the first day.</FieldError>
						)}
					</FieldContent>
					<DateInput
						id={`${id}-last`}
						required
						disabled={release.pending}
						className="w-full @md/field-group:w-56"
						value={draft.lastDay || null}
						onValueChange={(value) => setDraft({ ...draft, lastDay: value ?? "" })}
					/>
				</Field>
				<Field orientation="responsive">
					<FieldContent>
						<FieldLabel>Use allowed through (UTC)</FieldLabel>
						<FieldDescription>
							From the study protocol. After this day the dataset must be deleted or anonymized.
						</FieldDescription>
					</FieldContent>
					<DateInput
						required
						disabled={release.pending}
						className="w-full @md/field-group:w-56"
						value={draft.usePermittedThrough || null}
						onValueChange={(value) => setDraft({ ...draft, usePermittedThrough: value ?? "" })}
					/>
				</Field>
				<Field orientation="horizontal" invalid={missingAcknowledgement}>
					<Checkbox
						checked={acknowledged}
						disabled={release.pending}
						onCheckedChange={setAcknowledged}
					/>
					<FieldContent>
						<FieldLabel>
							I give this file only to the research team, and I will check removals before it is
							used again.
						</FieldLabel>
						{missingAcknowledgement && (
							<FieldError match>Confirm this before you export.</FieldError>
						)}
					</FieldContent>
				</Field>
				<Button pending={release.pending} type="submit" className="w-fit">
					{release.pending ? "Exporting…" : "Export and download"}
				</Button>
			</FieldGroup>
		</form>
	);
}

function ReleaseReceipt({ receipt }: { receipt: ResearchReleaseReceipt }) {
	return (
		<section aria-labelledby="research-release-receipt" className="space-y-2 rounded-lg border p-4">
			<h3 id="research-release-receipt" className="font-medium">
				Dataset exported
			</h3>
			<p className="text-sm text-muted-foreground">
				The file downloaded once. Hephaestus does not keep it, so you cannot download it again.
			</p>
			<DescriptionList variant="compact">
				<DescriptionListRow label="Dataset">
					<code className="break-all">{receipt.datasetId}</code>
				</DescriptionListRow>
				<DescriptionListRow label="Days">
					{formatUtcDayRange(utcDay(receipt.window.from), utcDay(lastDayBefore(receipt.window.to)))}{" "}
					(UTC)
				</DescriptionListRow>
				<DescriptionListRow label="Use allowed through">
					{formatCalendarDate(utcDay(lastDayBefore(receipt.useUntil)))} (UTC)
				</DescriptionListRow>
				<DescriptionListRow label="Participants">
					{receipt.minimumParticipants} or more
				</DescriptionListRow>
			</DescriptionList>
		</section>
	);
}
