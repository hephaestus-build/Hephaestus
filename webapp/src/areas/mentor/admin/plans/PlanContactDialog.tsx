import { type SubmitEvent, useId, useState } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";
import { isVisibleReference } from "@/lib/item-reference";

import type { MentoringPlan } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogBody,
	DialogClose,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogForm,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import { Field, FieldDescription, FieldLabel } from "@/components/ui/field";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
} from "@/components/ui/select";
import { SelectEmpty, SelectInput, SelectList } from "@/components/ui/select-search";
import { Skeleton } from "@/components/ui/skeleton";
import { RefGroup } from "@/integrations/items/ItemReference";
import type { PanelState } from "@/lib/panel-state";
import { nameOrder } from "@/lib/text";

import { memberIdentities, type PlanMember } from "./PlanAudienceDialog";

export interface PlanContactDialogProps {
	/** The plan whose contact is being chosen; `null` keeps the dialog closed. */
	plan: Pick<MentoringPlan, "id" | "contact"> | null;
	members: PanelState<{ members: readonly PlanMember[] }>;
	pending: boolean;
	/** Why the server refused the last try. */
	error?: unknown;
	/** The last try was refused because the plan had changed. `plan` holds its state now. */
	changedElsewhere?: boolean;
	/** `null` names nobody. */
	onSave: (accountId: string | null) => void;
	onClose: () => void;
}

/** Chooses the person whom people can ask about a plan. A change counts at once, as with the people of a plan. */
export function PlanContactDialog({ plan, onClose, ...rest }: PlanContactDialogProps) {
	return (
		<Dialog
			open={plan !== null}
			onOpenChange={(open) => {
				if (!open && !rest.pending) {
					onClose();
				}
			}}
		>
			{plan !== null && <ContactContent key={plan.id} plan={plan} {...rest} />}
		</Dialog>
	);
}

const NOBODY = "nobody";

function ContactContent({
	plan: { contact },
	members,
	pending,
	error,
	changedElsewhere = false,
	onSave,
}: Omit<PlanContactDialogProps, "plan" | "onClose"> & {
	plan: NonNullable<PlanContactDialogProps["plan"]>;
}) {
	const id = useId();
	const [chosen, setChosen] = useState(contact?.accountId ?? NOBODY);
	// The person sees that they are named only once they can sign in.
	const signedIn =
		members.status === "ready" ? members.members.filter((member) => member.signedIn) : [];
	const people: Pick<PlanMember, "accountId" | "name" | "identities">[] = [...signedIn].sort(
		(one, other) => nameOrder.compare(one.name, other.name),
	);
	// The contact can have left the member list, and must stay visible to be replaced.
	if (contact && !people.some(({ accountId }) => accountId === contact.accountId)) {
		people.unshift({ ...contact, identities: [] });
	}

	const selected = people.find((person) => person.accountId === chosen);
	const duplicate =
		selected &&
		people.some((person) => person.accountId !== chosen && person.name === selected.name);
	const selection =
		selected && duplicate === true
			? `${selected.name} (${memberIdentities(selected) || `Member ${selected.accountId}`})`
			: (selected?.name ?? "Nobody");

	function submit(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		if (!pending) {
			onSave(chosen === NOBODY ? null : chosen);
		}
	}

	return (
		<DialogContent data-agent-hidden showCloseButton={!pending} className="sm:max-w-lg">
			<DialogForm onSubmit={submit}>
				<DialogHeader>
					<DialogTitle>Change the person to ask</DialogTitle>
					<DialogDescription>
						Ask first. Everyone with access sees the contact’s name. After publication, the contact
						can remove their name.
					</DialogDescription>
				</DialogHeader>
				<DialogBody className="space-y-4 py-1">
					{members.status === "loading" && (
						<LoadingRegion label="Loading members">
							<Skeleton className="h-8 w-full" />
						</LoadingRegion>
					)}
					{members.status === "error" && (
						<QueryErrorAlert
							title="We could not load the members"
							retrySubject="members"
							error={members.error}
							pending={members.pending}
							onRetry={members.onRetry}
						/>
					)}
					{members.status === "ready" && (
						<Field>
							<FieldLabel htmlFor={id}>Person to ask</FieldLabel>
							<Select
								id={id}
								items={[
									{ value: NOBODY, label: "Nobody" },
									...people.map((person) => ({
										value: person.accountId,
										label: person.name,
										keywords: [memberIdentities(person)],
									})),
								]}
								value={chosen}
								onValueChange={requireSelection(setChosen)}
								disabled={pending}
							>
								<SelectTrigger className="min-h-9 w-full justify-between text-start font-normal whitespace-normal data-[size=default]:h-auto">
									<span className="min-w-0 wrap-anywhere">{selection}</span>
								</SelectTrigger>
								<SelectContent align="start" alignItemWithTrigger={false} aria-label="Members">
									<SelectInput placeholder="Search members…" aria-label="Search members" />
									<SelectEmpty>No members found.</SelectEmpty>
									<SelectList aria-label="Members">
										<SelectItem value={NOBODY}>Nobody</SelectItem>
										{people.map(({ accountId, name, identities }) => {
											const visible = identities.filter((ref) => isVisibleReference(ref));
											return (
												<SelectItem key={accountId} value={accountId}>
													<span className="grid min-w-0 gap-0.5 wrap-anywhere whitespace-normal">
														{name}
														<span className="text-xs text-muted-foreground">
															{visible.length > 0 ? (
																<RefGroup items={visible} level="placed" interactive={false} />
															) : (
																`Member ${accountId}`
															)}
														</span>
													</span>
												</SelectItem>
											);
										})}
									</SelectList>
								</SelectContent>
							</Select>
							<FieldDescription>
								You can choose members who have signed in to Hephaestus.
							</FieldDescription>
						</Field>
					)}
					<AlertRegion>
						{changedElsewhere && (
							<Alert variant="warning">
								<AlertTitle>Somebody changed this plan while you chose</AlertTitle>
								<AlertDescription>
									{contact === undefined
										? "The plan names nobody to ask now."
										: `The person to ask is ${contact.name} now.`}{" "}
									Your choice here is not saved yet. Check it, then save again.
								</AlertDescription>
							</Alert>
						)}
					</AlertRegion>
					{error != null && (
						<QueryErrorAlert title="We could not save the person to ask" error={error} />
					)}
				</DialogBody>
				<DialogFooter>
					<DialogClose render={<Button type="button" variant="outline" disabled={pending} />}>
						Cancel
					</DialogClose>
					<Button type="submit" pending={pending} disabled={members.status !== "ready"}>
						{pending ? "Saving…" : "Save person"}
					</Button>
				</DialogFooter>
			</DialogForm>
		</DialogContent>
	);
}
