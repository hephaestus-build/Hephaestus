import { CheckCircle2Icon, ChevronDownIcon, UserSearchIcon } from "lucide-react";
import {
	type ComponentProps,
	type ComponentType,
	type ReactNode,
	type RefObject,
	useId,
	useRef,
	useState,
} from "react";
import { LoadingRegion } from "@/components/ui/loading-region";
import { loginProvider } from "@/domain/accounts/login";

import type { PersonDataProvider, PersonDataRequest } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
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
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";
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
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { formatNumber } from "@/lib/numbers";
import { problemStatusOf } from "@/lib/problem-detail";

import {
	type ExternalCopiesResolution,
	InstancePersonDataEraseDialog,
} from "./InstancePersonDataEraseDialog";

export interface PersonIdentityInput {
	inputId: string;
	serverId: string;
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

export interface PersonLabels {
	AccountRef: ComponentType<{ name: string; provider?: string }>;
	ProviderLink: ComponentType<{ href: string; children: ReactNode }>;
}

export interface InstancePersonDataPageProps extends PersonLabels {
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

const STORE_STATE_LABELS = {
	NOT_DONE: "Not done yet",
	DONE: "Done",
	NOT_CONFIRMED: "Not confirmed",
} satisfies Record<PersonDataRequest["stores"][number]["state"], string>;

function providerLabel(provider: PersonDataProvider): string {
	return `${loginProvider(provider.type).name} · ${provider.serverUrl}`;
}

/** The name of the account and the login of each identity, as far as Hephaestus knows them. */
function namesOf(
	AccountRef: PersonLabels["AccountRef"],
	scope: NonNullable<PersonDataRequest["scope"]>,
	providerById: Map<number, PersonDataProvider>,
) {
	const names = new Map<string, ReactNode>();
	if (scope.accountName !== undefined) {
		names.set(scope.accountName, scope.accountName);
	}
	for (const { login, serverId } of scope.identities) {
		if (login === undefined) {
			continue;
		}
		const provider = providerById.get(serverId);
		if (!provider) {
			names.set(login, login);
			continue;
		}
		const source = providerLabel(provider);
		names.set(
			`${login} (${source})`,
			<>
				<AccountRef name={login} provider={provider.type} /> ({source})
			</>,
		);
	}
	return Array.from(names, ([key, content]) => ({ key, content }));
}

function isWebAddress(locator: string): boolean {
	return /^https?:\/\//u.test(locator);
}

/** One line per direct message for unconfirmed answers and possible earlier posts of answers sent again. */
const UNCONFIRMED_ANSWERS =
	/^(?<tool>[a-z]+):[^/]+\/(?<channel>[^?]+)\?after=(?<after>\d+)\.\d+&answers=(?<count>\d+)$/u;

function UnconfirmedAnswers({ locator }: { locator: string }) {
	const named = UNCONFIRMED_ANSWERS.exec(locator)?.groups;
	if (!named) {
		return null;
	}
	const count = Number(named.count);
	const tool = loginProvider(named.tool).name;
	return (
		<>
			{count === 1 ? "An answer" : `${count} answers`} in the direct message{" "}
			<code>{named.channel}</code> may still be in {tool}{" "}
			{count === 1
				? `in a post that ${tool} never confirmed. Its question is from`
				: `in posts that ${tool} never confirmed. The first question is from`}{" "}
			<time dateTime={new Date(Number(named.after) * 1000).toISOString()}>
				{formatDateTime(new Date(Number(named.after) * 1000))}
			</time>
			.{" "}
		</>
	);
}

/** The locator of a feedback copy that Hephaestus could not check, with the work that it may be on. */
const UNCHECKED_COPY = /^feedback-copy:(?<copy>[^?]+)(?:\?on=(?<work>https?:\/\/.+))?$/u;

function CopyLocator({
	locator,
	ProviderLink,
}: { locator: string } & Pick<PersonLabels, "ProviderLink">) {
	const unchecked = UNCHECKED_COPY.exec(locator)?.groups;
	const address = isWebAddress(locator) ? locator : unchecked?.work;
	return address === undefined ? (
		<code>{unchecked?.copy ?? locator}</code>
	) : (
		<ProviderLink href={address}>{address}</ProviderLink>
	);
}

export function InstancePersonDataPage({
	AccountRef,
	ProviderLink,
	providers,
	selection,
	onChange,
	onPreview,
	state,
}: InstancePersonDataPageProps) {
	const addIdentityRef = useRef<HTMLButtonElement>(null);
	const keepFocus = useFocusOnLeave(addIdentityRef);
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
					<CardTitle render={<h2>Find a person</h2>} />
					<CardDescription>
						Verify the requester through your privacy procedure first. Hephaestus matches only exact
						account IDs and provider user IDs, never names, logins or email addresses.
					</CardDescription>
				</CardHeader>
				<CardContent>
					<form
						onSubmit={(event) => {
							event.preventDefault();
							if (!busy) {
								onPreview();
							}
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
									readOnly={busy}
									onChange={(event) => onChange({ ...selection, accountId: event.target.value })}
								/>
								<FieldDescription>Optional when you add a provider identity.</FieldDescription>
							</Field>
							{selection.identities.map((identity, index) => {
								const tool = loginProvider(
									providers.find((provider) => String(provider.id) === identity.serverId)?.type,
								);
								return (
									<FieldSet key={identity.inputId} ref={keepFocus}>
										<FieldLegend variant="label">Provider identity {index + 1}</FieldLegend>
										<Field>
											<FieldLabel>Provider instance</FieldLabel>
											<Select
												items={providerItems}
												value={identity.serverId === "" ? null : identity.serverId}
												required
												disabled={busy}
												onValueChange={(value) =>
													updateIdentity(index, {
														serverId: value ?? undefined,
														providerTeamId: "",
													})
												}
											>
												<SelectTrigger className="w-full">
													<SelectValue placeholder="Select a provider instance" />
												</SelectTrigger>
												<SelectContent aria-label={`Provider instance for identity ${index + 1}`} />
											</Select>
										</Field>
										<Field>
											<FieldLabel>Provider user ID</FieldLabel>
											<Input
												value={identity.subject}
												readOnly={busy}
												required
												autoComplete="off"
												maxLength={255}
												onChange={(event) => updateIdentity(index, { subject: event.target.value })}
											/>
										</Field>
										{tool.workspaceId && (
											<Field>
												<FieldLabel>{tool.name} workspace ID</FieldLabel>
												<Input
													value={identity.providerTeamId}
													readOnly={busy}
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
											disabled={busy}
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
									ref={addIdentityRef}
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
													serverId: "",
													subject: "",
													providerTeamId: "",
												},
											],
										})
									}
								>
									Add provider identity
								</Button>
								<Button type="submit" disabled={busy || !hasSubject} focusableWhenDisabled={busy}>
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
				<LoadingRegion label="Loading preview">
					<Skeleton className="h-64 w-full" />
				</LoadingRegion>
			)}
			<AlertRegion>{loadConflict && loadError}</AlertRegion>
			{!loadConflict && loadError}
			{state.status === "ready" && (
				<RequestCard
					AccountRef={AccountRef}
					ProviderLink={ProviderLink}
					key={state.request.id}
					state={state}
					providers={providers}
				/>
			)}
		</div>
	);
}

/** Who the request is about: the IDs, with the name and the logins that Hephaestus knows for them. */
function ResolvedPerson({
	AccountRef,
	scope,
	providerById,
	check,
}: Pick<PersonLabels, "AccountRef"> & {
	scope: NonNullable<PersonDataRequest["scope"]>;
	providerById: Map<number, PersonDataProvider>;
	/** Asks the admin to check the person, while an erasure can still start. */
	check: boolean;
}) {
	const id = useId();
	return (
		<section aria-labelledby={id} className="space-y-2">
			<h3 id={id} className="text-sm font-medium">
				Identities
			</h3>
			<ul className="space-y-1 text-sm">
				{scope.accountId !== undefined && (
					<li>
						Account <code>{scope.accountId}</code>: {scope.accountName ?? "name not known"}
					</li>
				)}
				{scope.identities.map((identity) => {
					const provider = providerById.get(identity.serverId);
					return (
						<li key={`${identity.serverId}:${identity.subject}:${identity.providerTeamId ?? ""}`}>
							{provider ? providerLabel(provider) : `Provider ${identity.serverId}`}: user{" "}
							<code>{identity.subject}</code>
							{identity.providerTeamId !== undefined && (
								<>
									{" "}
									in {loginProvider(provider?.type).name} workspace{" "}
									<code>{identity.providerTeamId}</code>
								</>
							)}
							,{" "}
							{identity.login === undefined ? (
								"login not known"
							) : (
								<>
									login <AccountRef name={identity.login} provider={provider?.type} />
								</>
							)}
						</li>
					);
				})}
			</ul>
			{check && (
				<p className="text-sm text-muted-foreground">
					{scope.identities.some(({ login }) => login === undefined)
						? "Check that this is the person of the request. Hephaestus does not know every login, so compare those IDs with the ones in the request."
						: "Check that this is the person of the request."}
				</p>
			)}
		</section>
	);
}

function storeCountOf({ stores }: PersonDataRequest) {
	return `${stores.length} ${stores.length === 1 ? "store" : "stores"}`;
}

function isProcessed({ state }: PersonDataRequest) {
	return state !== "PREVIEW" && state !== "EXPIRED";
}

function RequestHeader({
	request,
	headingRef,
}: {
	request: PersonDataRequest;
	headingRef: RefObject<HTMLHeadingElement | null>;
}) {
	const processed = isProcessed(request);
	const doneStores = request.stores.filter((store) => store.state === "DONE").length;
	const storeCount = storeCountOf(request);
	const waitingForWrites = request.state === "ERASING" && request.waitingFor === "OPEN_WRITES";
	const waitingForReplies =
		request.state === "ERASING" && request.waitingFor === "SLACK_REPLY_DELETION";
	const waitingForAnswer =
		request.state === "FAILED" &&
		doneStores === request.stores.length &&
		request.externalDeliveries.some((delivery) => delivery.addedAfterConfirmation);

	return (
		<CardHeader>
			<CardTitle
				render={
					<h2 ref={headingRef} tabIndex={-1}>
						{waitingForWrites && "Waiting for earlier changes to finish"}
						{waitingForReplies && "Waiting until the replies are deleted"}
						{waitingForAnswer && "Data erased, new copies need your answer"}
						{!waitingForWrites &&
							!waitingForReplies &&
							!waitingForAnswer &&
							REQUEST_STATE_TITLES[request.state]}
					</h2>
				}
			/>
			<CardDescription>
				{processed
					? `Done in ${doneStores} of ${storeCount}. `
					: `An erasure covers ${storeCount}. `}
				{request.state === "PREVIEW" && (
					<>
						A delivery covers only records that this preview found. An erasure searches for the data
						again. This preview expires <RelativeTime value={request.expiresAt} upcoming />.
					</>
				)}
				{waitingForWrites &&
					"Some changes that started before this erasure are still being saved. Hephaestus waits for them, because they can include data about this person. "}
				{waitingForReplies &&
					"Hephaestus is deleting its own replies. It can take up to 24 hours until every delete is confirmed. "}
				{request.state === "ERASING" && "This page refreshes until the job finishes."}
				{waitingForAnswer &&
					"Hephaestus erased this person’s data. Copies outside Hephaestus appeared during the erasure, so the request stays open. Resume to say what happened to them."}
				{request.state === "FAILED" &&
					!waitingForAnswer &&
					`Stores already erased stay erased. Resume to finish the rest (failure code ${request.failureCode ?? "unknown"}).`}
				{request.state === "COMPLETE" &&
					"Some stores keep a limited record on purpose, for example the provider user ID, which marks the person as erased. The audit record keeps the request and the acting admin, not erased content or identities. Provider records that still exist upstream can be mirrored again, but Hephaestus does not process them."}
				{request.state === "EXPIRED" && "Preview again to deliver or erase."}
			</CardDescription>
		</CardHeader>
	);
}

function RequestCard({
	AccountRef,
	ProviderLink,
	state,
	providers,
}: PersonLabels & {
	state: Extract<InstancePersonDataPageState, { status: "ready" }>;
	providers: PersonDataProvider[];
}) {
	const { request } = state;
	const headingRef = useRef<HTMLHeadingElement>(null);
	const actionConflict = problemStatusOf(state.actionError) === 409;
	const actionError =
		state.actionError === undefined ? null : (
			<QueryErrorAlert error={state.actionError} title="The request was not accepted" />
		);
	const processed = isProcessed(request);
	const storeCount = storeCountOf(request);
	const canErase = request.state === "PREVIEW" || request.state === "FAILED";
	const adminCopies = request.externalDeliveries.filter(
		(delivery) => delivery.handler !== "HEPHAESTUS",
	);
	const hephaestusReplies = request.externalDeliveries.filter(
		(delivery) => delivery.handler === "HEPHAESTUS",
	);
	const providerById = new Map(providers.map((provider) => [provider.id, provider]));

	return (
		<Card>
			<RequestHeader request={request} headingRef={headingRef} />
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
					<ResolvedPerson
						AccountRef={AccountRef}
						scope={request.scope}
						providerById={providerById}
						check={canErase}
					/>
				)}
				{request.state === "PREVIEW" && !request.dataFound && (
					<Alert variant="warning">
						<AlertTitle>No data found</AlertTitle>
						<AlertDescription>
							Hephaestus holds no data for these identities. Check the provider instance and the
							provider user ID, then preview again.
						</AlertDescription>
					</Alert>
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
										{delivery.addedAfterConfirmation && "Added after the confirmation. "}
										{delivery.handler === "DELETE_FAILED" &&
											"Hephaestus could not delete this reply. "}
										<UnconfirmedAnswers locator={delivery.locator} />
										{UNCHECKED_COPY.test(delivery.locator) &&
											"Hephaestus could not check this work. A comment from it may still be there. "}
										Workspace {delivery.workspaceId}:{" "}
										<CopyLocator ProviderLink={ProviderLink} locator={delivery.locator} />
									</li>
								))}
							</ul>
						</AlertDescription>
					</Alert>
				)}
				{hephaestusReplies.length > 0 && (
					<section aria-labelledby={`${request.id}-replies`} className="space-y-2">
						<h3 id={`${request.id}-replies`} className="text-sm font-medium">
							Replies that Hephaestus deletes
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
				<Collapsible>
					<CollapsibleTrigger render={<Button variant="ghost" size="sm" />}>
						<ChevronDownIcon aria-hidden />
						Show {storeCount}
					</CollapsibleTrigger>
					<CollapsibleContent>
						<Table aria-label="Data stores">
							<TableHeader>
								<TableRow>
									<TableHead>Store</TableHead>
									<TableHead numeric>Records</TableHead>
									{processed && <TableHead>State</TableHead>}
								</TableRow>
							</TableHeader>
							<TableBody>
								{request.stores.map((store) => (
									<TableRow key={store.name}>
										<TableCell>
											<code>{store.name}</code>
										</TableCell>
										<TableCell numeric>{formatNumber(store.records)}</TableCell>
										{processed && <TableCell>{STORE_STATE_LABELS[store.state]}</TableCell>}
									</TableRow>
								))}
							</TableBody>
						</Table>
					</CollapsibleContent>
				</Collapsible>
				{canErase && (
					<RequestActions
						state={state}
						names={request.scope ? namesOf(AccountRef, request.scope, providerById) : []}
						externalDeliveryCount={adminCopies.length}
						headingRef={headingRef}
					/>
				)}
			</CardContent>
		</Card>
	);
}

/** The actions of a request that an erasure can still change. They leave when the erasure starts. */
function RequestActions({
	state,
	names,
	externalDeliveryCount,
	headingRef,
}: Pick<ComponentProps<typeof InstancePersonDataEraseDialog>, "names" | "externalDeliveryCount"> & {
	state: Extract<InstancePersonDataPageState, { status: "ready" }>;
	headingRef: RefObject<HTMLHeadingElement | null>;
}) {
	const [eraseOpen, setEraseOpen] = useState(false);
	const keepFocus = useFocusOnLeave(headingRef);
	const { request, pendingAction } = state;
	return (
		<>
			<div ref={keepFocus} className="flex flex-wrap items-center gap-2">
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
			<InstancePersonDataEraseDialog
				open={eraseOpen}
				onOpenChange={setEraseOpen}
				resume={request.state === "FAILED"}
				names={names}
				externalDeliveryCount={externalDeliveryCount}
				onConfirm={state.onErase}
			/>
		</>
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
