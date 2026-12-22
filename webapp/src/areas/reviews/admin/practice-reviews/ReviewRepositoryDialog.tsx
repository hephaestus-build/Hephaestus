import { Link } from "@tanstack/react-router";
import { AlertCircleIcon } from "lucide-react";
import { type SubmitEvent, useState } from "react";

import type { MonitoredRepositoryOptions } from "@/areas/practices/admin/practices/WorkspacePracticeRepositoryCard";
import { InlineLink } from "@/components/common/InlineLink";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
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
import { Input } from "@/components/ui/input";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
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
	const [chosen, setChosen] = useState<string | null>(null);
	const [budget, setBudget] = useState("");
	const [submitted, setSubmitted] = useState(false);
	const options = repositories.status === "ready" ? repositories.options : [];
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
								<Select
									items={options.map((option) => ({ value: option.itemId, label: option.name }))}
									value={chosen}
									disabled={pending || options.length === 0}
									onValueChange={setChosen}
								>
									<SelectTrigger className="w-full">
										<SelectValue
											placeholder={
												repositories.status === "loading"
													? "Loading repositories…"
													: "Choose a monitored repository"
											}
										/>
									</SelectTrigger>
									<SelectContent aria-label="Monitored repositories">
										{options.map((option) => (
											<SelectItem key={option.itemId} value={option.itemId}>
												{option.name}
											</SelectItem>
										))}
									</SelectContent>
								</Select>
							</>
						)}
						{repositories.status === "ready" && options.length === 0 && (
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
