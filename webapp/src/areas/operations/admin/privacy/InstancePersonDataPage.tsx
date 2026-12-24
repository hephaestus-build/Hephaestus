import { CheckCircle2Icon, ChevronDownIcon, UserSearchIcon } from "lucide-react";
import { useState } from "react";

import type { PersonDataProvider, PersonDataRequest } from "@/api/types.gen";
import { EmptyState } from "@/components/common/EmptyState";
import { InlineLink } from "@/components/common/InlineLink";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { RelativeTime } from "@/components/common/RelativeTime";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from "@/components/ui/collapsible";
import {
	Field,
	FieldDescription,
	FieldGroup,
	FieldLabel,
	FieldLegend,
	FieldSet,
} from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { formatDateTime } from "@/lib/dates";
import { problemStatusOf } from "@/lib/problem-detail";

import {
	type ExternalCopiesResolution,
	InstancePersonDataEraseDialog,
} from "./InstancePersonDataEraseDialog";

export interface PersonIdentityInput {
	inputId: string;
	providerId: string;
	subject: string;
	providerTeamId: string;
}
export interface PersonSelectionInput {
	accountId: string;
	identities: PersonIdentityInput[];
}
export type InstancePersonDataPageState =
	| { status: "empty" }
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| {
			status: "ready";
			request: PersonDataRequest;
			pendingAction?: "deliver" | "erase";
			/** A rejected delivery or erasure; the preview stays on screen. */
			actionError?: unknown;
			/** Hands the preview's records to the person's own data exports. The admin never receives them. */
			onDeliver: () => void;
			onErase: (resolution: ExternalCopiesResolution) => void;
	  };

export interface InstancePersonDataPageProps {
	providers: PersonDataProvider[];
	selection: PersonSelectionInput;
	onChange: (selection: PersonSelectionInput) => void;
	onPreview: () => void;
	state: InstancePersonDataPageState;
}

const MAX_IDENTITIES = 32;

const REQUEST_STATE_TITLES = {
	PREVIEW: "Preview",
	ERASING: "Erasure in progress",
	FAILED: "Erasure stopped",
	COMPLETE: "Erasure complete",
	EXPIRED: "Preview expired",
} satisfies Record<PersonDataRequest["state"], string>;

function providerLabel(provider: PersonDataProvider): string {
	return `${provider.type} · ${provider.serverUrl}`;
}

function isWebAddress(locator: string): boolean {
	return /^https?:\/\//u.test(locator);
}

/** The locator of all answers in one Slack direct message that Slack never confirmed. */
const UNCONFIRMED_ANSWERS =
	/^slack:[^/]+\/(?<channel>[^?]+)\?after=(?<after>\d+)\.\d+&answers=(?<count>\d+)$/u;

function UnconfirmedAnswers({ locator }: { locator: string }) {
	const named = UNCONFIRMED_ANSWERS.exec(locator)?.groups;
	if (!named) {
		return null;
	}
	const count = Number(named.count);
	return (
		<>
			{count === 1 ? "An answer" : `${count} answers`} in the direct message{" "}
			<code>{named.channel}</code> may still be in Slack, which never confirmed{" "}
			{count === 1 ? "it. Its question is from" : "them. The first question is from"}{" "}
			<time dateTime={new Date(Number(named.after) * 1000).toISOString()}>
				{formatDateTime(new Date(Number(named.after) * 1000))}
			</time>
			.{" "}
		</>
	);
}

/** The locator of a feedback copy that Hephaestus could not check, with the work that it may be on. */
const UNCHECKED_COPY = /^feedback-copy:(?<copy>[^?]+)(?:\?on=(?<work>https?:\/\/.+))?$/u;

function CopyLocator({ locator }: { locator: string }) {
	const unchecked = UNCHECKED_COPY.exec(locator)?.groups;
	const address = isWebAddress(locator) ? locator : unchecked?.work;
	return address === undefined ? (
		<code>{unchecked?.copy ?? locator}</code>
	) : (
		<InlineLink href={address} external>
			{address}
		</InlineLink>
	);
}

export function InstancePersonDataPage({
	providers,
	selection,
	onChange,
	onPreview,
	state,
}: InstancePersonDataPageProps) {
	const busy =
		state.status === "loading" ||
		(state.status === "ready" &&
			(state.request.state === "ERASING" || state.pendingAction !== undefined));
	const providerItems = providers.map((provider) => ({
		value: String(provider.id),
		label: providerLabel(provider),
	}));
	const updateIdentity = (index: number, patch: Partial<PersonIdentityInput>) =>
		onChange({
			...selection,
			identities: selection.identities.map((identity, position) =>
				position === index ? { ...identity, ...patch } : identity,
			),
		});
	const hasSubject =
		selection.accountId !== "" || selection.identities.some((identity) => identity.subject !== "");

	const loadConflict = state.status === "error" && problemStatusOf(state.error) === 409;
	const loadError =
		state.status === "error" ? (
			<QueryErrorAlert
				error={state.error}
				title="We could not complete the request"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		) : null;

	return (
		<div className="space-y-6">
			<Card>
				<CardHeader>
					<CardTitle>Find a person</CardTitle>
					<CardDescription>
						Verify the requester through your privacy procedure first. Hephaestus matches only exact
						account IDs and provider user IDs, never names, logins or email addresses.
					</CardDescription>
				</CardHeader>
				<CardContent>
					<form
						onSubmit={(event) => {
							event.preventDefault();
							onPreview();
						}}
					>
						<FieldGroup>
							<Field>
								<FieldLabel>Account ID</FieldLabel>
								<Input
									inputMode="numeric"
									pattern="[1-9][0-9]*"
									autoComplete="off"
									value={selection.accountId}
									disabled={busy}
									onChange={(event) => onChange({ ...selection, accountId: event.target.value })}
								/>
								<FieldDescription>Optional when you add a provider identity.</FieldDescription>
							</Field>
							{selection.identities.map((identity, index) => {
								const isSlack =
									providers.find((provider) => String(provider.id) === identity.providerId)
										?.type === "SLACK";
								return (
									<FieldSet key={identity.inputId} disabled={busy}>
										<FieldLegend variant="label">Provider identity {index + 1}</FieldLegend>
										<Field>
											<FieldLabel>Provider instance</FieldLabel>
											<Select
												items={providerItems}
												value={identity.providerId === "" ? null : identity.providerId}
												required
												disabled={busy}
												onValueChange={(value) =>
													updateIdentity(index, { providerId: value, providerTeamId: "" })
												}
											>
												<SelectTrigger className="w-full">
													<SelectValue placeholder="Select a provider instance" />
												</SelectTrigger>
												<SelectContent aria-label={`Provider instance for identity ${index + 1}`}>
													{providerItems.map((item) => (
														<SelectItem key={item.value} value={item.value}>
															{item.label}
														</SelectItem>
													))}
												</SelectContent>
											</Select>
										</Field>
										<Field>
											<FieldLabel>Provider user ID</FieldLabel>
											<Input
												value={identity.subject}
												required
												autoComplete="off"
												maxLength={255}
												onChange={(event) => updateIdentity(index, { subject: event.target.value })}
											/>
										</Field>
										{isSlack && (
											<Field>
												<FieldLabel>Slack workspace ID</FieldLabel>
												<Input
													value={identity.providerTeamId}
													required
													autoComplete="off"
													maxLength={255}
													onChange={(event) =>
														updateIdentity(index, { providerTeamId: event.target.value })
													}
												/>
											</Field>
										)}
										<Button
											type="button"
											variant="outline"
											className="w-fit"
											onClick={() =>
												onChange({
													...selection,
													identities: selection.identities.filter(
														(_, position) => position !== index,
													),
												})
											}
										>
											Remove identity {index + 1}
										</Button>
									</FieldSet>
								);
							})}
							<div className="flex flex-wrap gap-2">
								<Button
									type="button"
									variant="outline"
									disabled={busy || selection.identities.length >= MAX_IDENTITIES}
									onClick={() =>
										onChange({
											...selection,
											identities: [
												...selection.identities,
												{
													inputId: crypto.randomUUID(),
													providerId: "",
													subject: "",
													providerTeamId: "",
												},
											],
										})
									}
								>
									Add provider identity
								</Button>
								<Button type="submit" disabled={busy || !hasSubject}>
									Preview data
								</Button>
							</div>
						</FieldGroup>
					</form>
				</CardContent>
			</Card>
			{state.status === "empty" && (
				<EmptyState
					icon={<UserSearchIcon />}
					title="No person selected"
					headingLevel={2}
					description="Enter an account ID or a provider identity, then preview what Hephaestus holds about them."
				/>
			)}
			{state.status === "loading" && (
				<div aria-busy="true">
					<Skeleton className="h-64 w-full" />
					<span className="sr-only">Loading preview</span>
				</div>
			)}
			<AlertRegion>{loadConflict && loadError}</AlertRegion>
			{!loadConflict && loadError}
			{state.status === "ready" && (
				<RequestCard key={state.request.id} state={state} providers={providers} />
			)}
		</div>
	);
}

function RequestCard({
	state,
	providers,
}: {
	state: Extract<InstancePersonDataPageState, { status: "ready" }>;
	providers: PersonDataProvider[];
}) {
	const [eraseOpen, setEraseOpen] = useState(false);
	const { request, pendingAction } = state;
	const actionConflict = problemStatusOf(state.actionError) === 409;
	const actionError =
		state.actionError === undefined ? null : (
			<QueryErrorAlert error={state.actionError} title="The request was not accepted" />
		);
	const processed = request.state !== "PREVIEW" && request.state !== "EXPIRED";
	const stores = Object.entries(request.counts).sort(([a], [b]) => a.localeCompare(b));
	const holds = ([store, count]: [string, number]) =>
		count > 0 || (request.completed[store] ?? 0) > 0;
	const heldStores = stores.filter(holds);
	const emptyStores = stores.filter((entry) => !holds(entry)).map(([store]) => store);
	const rowCount = stores.reduce((sum, [, count]) => sum + count, 0);
	const canErase = request.state === "PREVIEW" || request.state === "FAILED";
	const waitingForWrites = request.state === "ERASING" && request.waitingFor === "OPEN_WRITES";
	// The other waits are for Slack to delete Hephaestus's own messages: its replies, or the mentor's posts.
	const waitingForSlack =
		request.state === "ERASING" && request.waitingFor !== undefined && !waitingForWrites;
	const adminCopies = request.externalDeliveries.filter(
		(delivery) => delivery.handler !== "HEPHAESTUS",
	);
	const hephaestusReplies = request.externalDeliveries.filter(
		(delivery) => delivery.handler === "HEPHAESTUS",
	);
	const providerById = new Map(providers.map((provider) => [provider.id, provider]));

	return (
		<Card>
			<CardHeader>
				<CardTitle>
					{waitingForWrites && "Waiting for earlier changes to finish"}
					{waitingForSlack && "Waiting for Slack to confirm deletion"}
					{!waitingForWrites && !waitingForSlack && REQUEST_STATE_TITLES[request.state]}
				</CardTitle>
				<CardDescription>
					{rowCount} {rowCount === 1 ? "row" : "rows"} in {heldStores.length} of {stores.length}{" "}
					{stores.length === 1 ? "store" : "stores"}.{" "}
					{request.state === "PREVIEW" && (
						<>
							Delivery and erasure use exactly these rows. If the data changes, preview again. This
							preview expires <RelativeTime value={request.expiresAt} upcoming />.
						</>
					)}
					{waitingForWrites &&
						"Some changes that started before this erasure are still being saved. Hephaestus waits for them, because they can include data about this person. "}
					{waitingForSlack &&
						"Hephaestus is deleting its own Slack replies. Slack can take up to 24 hours to answer every delete. "}
					{request.state === "ERASING" && "This page refreshes until the job finishes."}
					{request.state === "FAILED" &&
						`Stores already erased stay erased. Resume to finish the rest (failure code ${request.failureCode ?? "unknown"}).`}
					{request.state === "COMPLETE" &&
						"The audit record keeps store counts and the acting admin, not erased content or identities. Provider records that still exist upstream can be mirrored again, but Hephaestus does not process them."}
					{request.state === "EXPIRED" && "Preview again to deliver or erase."}
				</CardDescription>
			</CardHeader>
			<CardContent className="space-y-6">
				<AlertRegion>{actionConflict && actionError}</AlertRegion>
				{!actionConflict && actionError}
				<AlertRegion>
					{request.state === "PREVIEW" && request.deliveredAt !== undefined && (
						<Alert>
							<CheckCircle2Icon aria-hidden />
							<AlertTitle>Delivered to the person</AlertTitle>
							<AlertDescription>
								The person can download these records in their settings, under Export your data,
								until this preview expires <RelativeTime value={request.expiresAt} upcoming />. You
								do not receive them. Tell the person that the records are ready.
							</AlertDescription>
						</Alert>
					)}
				</AlertRegion>
				{request.scope && (
					<section aria-labelledby={`${request.id}-scope`} className="space-y-2">
						<h3 id={`${request.id}-scope`} className="text-sm font-medium">
							Identities
						</h3>
						<ul className="space-y-1 text-sm">
							{request.scope.accountId !== undefined && (
								<li>
									Account <code>{request.scope.accountId}</code>
								</li>
							)}
							{request.scope.identities.map((identity) => {
								const provider = providerById.get(identity.providerId);
								return (
									<li
										key={`${identity.providerId}:${identity.subject}:${identity.providerTeamId ?? ""}`}
									>
										{provider ? providerLabel(provider) : `Provider ${identity.providerId}`}: user{" "}
										<code>{identity.subject}</code>
										{identity.providerTeamId !== undefined && (
											<>
												{" "}
												in Slack workspace <code>{identity.providerTeamId}</code>
											</>
										)}
									</li>
								);
							})}
						</ul>
					</section>
				)}
				{canErase && adminCopies.length > 0 && (
					<Alert variant="warning">
						<AlertTitle>Feedback is still posted on providers</AlertTitle>
						<AlertDescription>
							<p>
								Erasure does not remove provider comments. Remove them first. The runbook section on
								un-delivering external feedback explains how.
							</p>
							<p className="mt-2">
								If a line says that a provider write is unresolved, remove nothing for it yet.
								Hephaestus checks it after you start the erasure. When the check has ended, select{" "}
								<strong>Resume erasure…</strong> to see its result.
							</p>
							<ul className="mt-2 space-y-1">
								{adminCopies.map((delivery) => (
									<li key={`${delivery.workspaceId}:${delivery.locator}`} className="break-all">
										{delivery.handler === "DELETE_FAILED" &&
											"Hephaestus could not delete this reply. "}
										<UnconfirmedAnswers locator={delivery.locator} />
										{UNCHECKED_COPY.test(delivery.locator) &&
											"Hephaestus could not check this work. A comment from it may still be there. "}
										Workspace {delivery.workspaceId}: <CopyLocator locator={delivery.locator} />
									</li>
								))}
							</ul>
						</AlertDescription>
					</Alert>
				)}
				{hephaestusReplies.length > 0 && (
					<section aria-labelledby={`${request.id}-replies`} className="space-y-2">
						<h3 id={`${request.id}-replies`} className="text-sm font-medium">
							Slack replies that Hephaestus deletes
						</h3>
						<p className="text-sm text-muted-foreground">
							These are Hephaestus’s answers in this person’s own direct messages, and its replies
							to others that showed feedback about this person. Hephaestus deletes them during the
							erasure, so do not remove them by hand. A reply that it cannot delete is listed for
							you.
						</p>
						<ul className="space-y-1 text-sm">
							{hephaestusReplies.map((delivery) => (
								<li key={`${delivery.workspaceId}:${delivery.locator}`} className="break-all">
									Workspace {delivery.workspaceId}: <code>{delivery.locator}</code>
								</li>
							))}
						</ul>
					</section>
				)}
				<Table aria-label="Data stores">
					<TableHeader>
						<TableRow>
							<TableHead>Store</TableHead>
							<TableHead className="text-right">Rows</TableHead>
							{processed && <TableHead className="text-right">Erased</TableHead>}
						</TableRow>
					</TableHeader>
					<TableBody>
						{heldStores.map(([store, count]) => (
							<TableRow key={store}>
								<TableCell>
									<code>{store}</code>
								</TableCell>
								<TableCell className="text-right tabular-nums">{count}</TableCell>
								{processed && (
									<TableCell className="text-right tabular-nums">
										{request.completed[store] ?? "—"}
									</TableCell>
								)}
							</TableRow>
						))}
					</TableBody>
				</Table>
				{emptyStores.length > 0 && (
					<Collapsible>
						<CollapsibleTrigger render={<Button variant="ghost" size="sm" />}>
							<ChevronDownIcon aria-hidden />
							{emptyStores.length === 1 ? "1 store holds" : `${emptyStores.length} stores hold`} no
							rows
						</CollapsibleTrigger>
						<CollapsibleContent>
							<ul className="mt-2 columns-1 text-sm text-muted-foreground sm:columns-2 lg:columns-3">
								{emptyStores.map((store) => (
									<li key={store}>
										<code>{store}</code>
									</li>
								))}
							</ul>
						</CollapsibleContent>
					</Collapsible>
				)}
				{canErase && (
					<div className="flex flex-wrap items-center gap-2">
						{request.state === "PREVIEW" && <DeliverButton state={state} />}
						<Button
							pending={pendingAction === "erase"}
							variant="destructive"
							disabled={pendingAction !== undefined}
							onClick={() => setEraseOpen(true)}
						>
							{pendingAction === "erase" && "Starting erasure…"}
							{pendingAction !== "erase" &&
								(request.state === "FAILED" ? "Resume erasure…" : "Erase data…")}
						</Button>
					</div>
				)}
				<InstancePersonDataEraseDialog
					open={eraseOpen}
					onOpenChange={setEraseOpen}
					resume={request.state === "FAILED"}
					rowCount={rowCount}
					storeCount={heldStores.length}
					externalDeliveryCount={adminCopies.length}
					onConfirm={state.onErase}
				/>
			</CardContent>
		</Card>
	);
}

/**
 * Hands the preview's records to the person, never to the admin (ADR 0164). Only a preview of an account can be
 * delivered: an identity without an account has nowhere to receive them.
 */
function DeliverButton({
	state,
}: {
	state: Extract<InstancePersonDataPageState, { status: "ready" }>;
}) {
	const { request, pendingAction } = state;
	const hasAccount = request.scope?.accountId !== undefined;
	const delivered = request.deliveredAt !== undefined;
	return (
		<>
			<Button
				pending={pendingAction === "deliver"}
				variant="outline"
				disabled={!hasAccount || delivered || pendingAction !== undefined}
				onClick={state.onDeliver}
			>
				{pendingAction === "deliver" && "Delivering…"}
				{pendingAction !== "deliver" && (delivered ? "Delivered" : "Deliver to the person")}
			</Button>
			{!hasAccount && (
				<span className="text-sm text-muted-foreground">
					Only a preview of an account can be delivered. Preview the account to deliver.
				</span>
			)}
		</>
	);
}
