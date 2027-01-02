import { type SubmitEvent, useId, useState } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";

import type { Program } from "@/api/types.gen";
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
import type { PanelState } from "@/lib/panel-state";
import { nameOrder } from "@/lib/text";

import { memberLabel, type ProgramMember } from "./ProgramAudienceDialog";

export interface ProgramContactDialogProps {
	/** The program whose contact is being chosen; `null` keeps the dialog closed. */
	program: Pick<Program, "id" | "contact"> | null;
	members: PanelState<{ members: readonly ProgramMember[] }>;
	pending: boolean;
	/** Why the server refused the last try. */
	error?: unknown;
	/** The last try was refused because the program had changed. `program` holds its state now. */
	changedElsewhere?: boolean;
	/** `null` names nobody. */
	onSave: (accountId: string | null) => void;
	onClose: () => void;
}

/** Chooses the person whom people can ask about a program. A change counts at once, as with the people of a program. */
export function ProgramContactDialog({ program, onClose, ...rest }: ProgramContactDialogProps) {
	return (
		<Dialog
			open={program !== null}
			onOpenChange={(open) => {
				if (!open && !rest.pending) {
					onClose();
				}
			}}
		>
			{program !== null && <ContactContent key={program.id} program={program} {...rest} />}
		</Dialog>
	);
}

const NOBODY = "nobody";

function ContactContent({
	program: { contact },
	members,
	pending,
	error,
	changedElsewhere = false,
	onSave,
}: Omit<ProgramContactDialogProps, "program" | "onClose"> & {
	program: NonNullable<ProgramContactDialogProps["program"]>;
}) {
	const id = useId();
	const [chosen, setChosen] = useState(contact?.accountId ?? NOBODY);
	// The person sees that they are named only once they can sign in.
	const signedIn =
		members.status === "ready" ? members.members.filter((member) => member.signedIn) : [];
	const people: Pick<ProgramMember, "accountId" | "name" | "identities">[] = [...signedIn].sort(
		(one, other) => nameOrder.compare(one.name, other.name),
	);
	// The contact can have left the member list, and must stay visible to be replaced.
	if (contact && !people.some(({ accountId }) => accountId === contact.accountId)) {
		people.unshift({ ...contact, identities: [] });
	}

	const options = people.map((person) => ({
		...memberLabel(person),
		value: person.accountId,
		name: person.name,
	}));
	const selected = options.find((person) => person.value === chosen);
	const duplicate =
		selected &&
		people.some((person) => person.accountId !== chosen && person.name === selected.name);
	const selection =
		selected && duplicate === true ? selected.content : (selected?.name ?? "Nobody");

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
								items={[{ value: NOBODY, label: "Nobody" }, ...options]}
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
										{options.map(({ value, content }) => (
											<SelectItem key={value} value={value}>
												<span className="grid min-w-0 gap-0.5 wrap-anywhere whitespace-normal">
													{content}
												</span>
											</SelectItem>
										))}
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
								<AlertTitle>Somebody changed this program while you chose</AlertTitle>
								<AlertDescription>
									{contact === undefined
										? "The program names nobody to ask now."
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
