import { Link } from "@tanstack/react-router";
import { AlertCircleIcon } from "lucide-react";
import { type SubmitEvent, useState } from "react";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { describeText, referenceScope } from "@/integrations/items/ladder";
import { isAvailableReference } from "@/lib/item-reference";

import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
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
import {
	Field,
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
	FieldTitle,
} from "@/components/ui/field";
import { InlineLink } from "@/components/ui/inline-link";
import { Input } from "@/components/ui/input";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import type { MonitoredRepositoryOptions } from "@/hooks/use-monitored-repositories";
import { formatCapUsd } from "@/lib/money";
import { reviewBudgetError } from "@/lib/review-budget";

export interface RepositoryReviewInput {
	repositoryItemId: string;
	budgetUsd: string;
}

export interface ReviewRepositoryDialogProps {
	workspaceSlug: string;
	open: boolean;
	repositories: MonitoredRepositoryOptions;
	pending: boolean;
	/** Why the server started no review. */
	error?: string;
	onSubmit: (input: RepositoryReviewInput) => void;
	onClose: () => void;
}

/** Starts one review of a monitored repository. It asks for the budget first, and says what that limits. */
export function ReviewRepositoryDialog({ open, onClose, ...form }: ReviewRepositoryDialogProps) {
	return (
		<Dialog
			open={open}
			onOpenChange={(next) => {
				// The answer to a request lands in the dialog that sent it.
				if (!next && !form.pending) {
					onClose();
				}
			}}
		>
			<DialogContent showCloseButton={!form.pending}>
				<ReviewRepositoryForm {...form} />
			</DialogContent>
		</Dialog>
	);
}

function ReviewRepositoryForm({
	workspaceSlug,
	repositories,
	pending,
	error,
	onSubmit,
}: Omit<ReviewRepositoryDialogProps, "open" | "onClose">) {
	const [selection, setSelection] = useState<string | null>(null);
	const [budget, setBudget] = useState("");
	const [submitted, setSubmitted] = useState(false);
	const options =
		repositories.status === "ready"
			? repositories.options.filter(({ reference }) => isAvailableReference(reference))
			: [];
	const references = options.map(({ reference }) => reference);
	const scope = referenceScope(references);
	const items = options.map(({ itemId, reference }) => ({
		value: itemId,
		label: describeText(reference, "placed", undefined, scope),
		content: <ItemReference to={reference} level="placed" interactive={false} />,
	}));
	const selected = items.find(({ value }) => value === selection);
	const chosen = selected?.value ?? null;
	const budgetError = reviewBudgetError(budget);
	const missingRepository = submitted && chosen === null && options.length > 0;
	const shownBudgetError = submitted ? budgetError : null;

	const submit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		setSubmitted(true);
		if (pending || chosen === null || budgetError !== null) {
			return;
		}
		onSubmit({ repositoryItemId: chosen, budgetUsd: budget.trim() });
	};

	return (
		<DialogForm onSubmit={submit}>
			<DialogHeader>
				<DialogTitle>Review repository</DialogTitle>
				<DialogDescription>
					Hephaestus reviews the default branch against every practice that reviews repositories. It
					sends no feedback to anyone.
				</DialogDescription>
			</DialogHeader>
			<DialogBody className="space-y-4 py-1">
				<FieldGroup>
					<Field invalid={missingRepository}>
						{repositories.status === "error" ? (
							<>
								{/* No control to label while the list cannot load. */}
								<FieldTitle>Repository</FieldTitle>
								<QueryErrorAlert
									error={repositories.error}
									title="We could not load repositories"
									pending={repositories.pending}
									onRetry={repositories.onRetry}
								/>
							</>
						) : (
							<>
								<FieldLabel>Repository</FieldLabel>
								<ItemScope items={references}>
									<Select
										items={items}
										value={chosen}
										disabled={pending || options.length === 0}
										onValueChange={setSelection}
									>
										<SelectTrigger className="w-full">
											{selected?.content ?? (
												<SelectValue
													placeholder={
														repositories.status === "loading"
															? "Loading repositories…"
															: "Choose a monitored repository"
													}
												/>
											)}
										</SelectTrigger>
										<SelectContent aria-label="Monitored repositories">
											{items.map(({ value, label, content }) => (
												<SelectItem key={value} value={value} label={label}>
													{content}
												</SelectItem>
											))}
										</SelectContent>
									</Select>
								</ItemScope>
							</>
						)}
						{repositories.status === "ready" && repositories.options.length === 0 && (
							<FieldDescription>
								This workspace monitors no repositories yet. Add one in{" "}
								<InlineLink
									render={
										<Link to="/w/$workspaceSlug/admin/integrations" params={{ workspaceSlug }} />
									}
								>
									Integrations
								</InlineLink>{" "}
								first.
							</FieldDescription>
						)}
						{repositories.status === "ready" && repositories.options.length > options.length && (
							<FieldDescription>
								{options.length === 0
									? "No monitored repository is available for review."
									: "Some monitored repositories are unavailable for review."}
							</FieldDescription>
						)}
						{missingRepository && <FieldError match>Choose a repository.</FieldError>}
					</Field>
					<Field invalid={shownBudgetError !== null}>
						<FieldLabel>Budget (USD)</FieldLabel>
						<Input
							inputMode="decimal"
							autoComplete="off"
							placeholder="25"
							value={budget}
							disabled={pending}
							onChange={(event) => setBudget(event.currentTarget.value)}
						/>
						<FieldDescription>
							{budgetError === null
								? `The review stops when it has spent ${formatCapUsd(Number(budget))}. Its report keeps what it recorded until then.`
								: "The most that this review may spend on AI models."}
						</FieldDescription>
						{shownBudgetError !== null && <FieldError match>{shownBudgetError}</FieldError>}
					</Field>
				</FieldGroup>
				{error !== undefined && (
					<Alert variant="destructive">
						<AlertCircleIcon />
						<AlertTitle>We could not start the review</AlertTitle>
						<AlertDescription>{error}</AlertDescription>
					</Alert>
				)}
			</DialogBody>
			<DialogFooter>
				<DialogClose render={<Button type="button" variant="outline" disabled={pending} />}>
					Cancel
				</DialogClose>
				<Button type="submit" pending={pending} disabled={options.length === 0}>
					{pending ? "Requesting review…" : "Review repository"}
				</Button>
			</DialogFooter>
		</DialogForm>
	);
}
