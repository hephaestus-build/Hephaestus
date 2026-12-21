import { type ReactNode, type SubmitEvent, useState } from "react";

import type { LlmBudgetChoice } from "@/api/types.gen";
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
import { Field, FieldDescription, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { NumberInput, NumberInputControl } from "@/components/ui/number-input";

import { type Fx, FxApprox, fxCapHint } from "./fx";

export interface BudgetAmountDialogProps {
	open: boolean;
	title: string;
	description: ReactNode;
	fieldLabel: string;
	/** The limit in force today, in USD; `null`/`undefined` when the budget has no amount. */
	currentValueUsd?: number | null;
	/** What the budget is today. A person's "No limit" offers no second "No limit". */
	currentChoice: LlmBudgetChoice;
	pending: boolean;
	/** Rendered as this field's error, not a toast: the value that was rejected is still on screen. */
	serverError?: string | null;
	submitLabel: string;
	fx?: Fx;
	/** Defaults to `false`: a caller that has not thought about it gets no estimate, not a frozen one. */
	isCurrentMonth?: boolean;
	onOpenChange: (open: boolean) => void;
	/** `null` chooses "No limit"; a number (USD, >= 0, at most 2 decimals) is the limit. */
	onSubmit: (valueUsd: number | null) => void;
}

/**
 * The budget editor both budget dialogs share: one set of rules — USD, >= 0, cent precision,
 * `null` is "No limit", `0` pauses immediately — so the wrappers supply only the copy.
 */
export function BudgetAmountDialog({
	open,
	pending,
	onOpenChange,
	...contentProps
}: BudgetAmountDialogProps) {
	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			{/* Keyed on the amount the form seeds from, so the input never carries a stale value. */}
			{open && (
				<BudgetAmountDialogContent
					key={contentProps.currentValueUsd ?? contentProps.currentChoice}
					pending={pending}
					{...contentProps}
				/>
			)}
		</Dialog>
	);
}

type BudgetAmountDialogContentProps = Omit<BudgetAmountDialogProps, "open" | "onOpenChange">;

function BudgetAmountDialogContent({
	title,
	description,
	fieldLabel,
	currentValueUsd,
	currentChoice,
	pending,
	serverError,
	submitLabel,
	fx,
	isCurrentMonth = false,
	onSubmit,
}: BudgetAmountDialogContentProps) {
	const [value, setValue] = useState(currentValueUsd == null ? "" : String(currentValueUsd));
	// Withheld until the first submit so the field isn't red before anything was attempted.
	const [showError, setShowError] = useState(false);
	// The server error stays until the amount is edited, so it reads as "this value was rejected".
	const [dismissedServerError, setDismissedServerError] = useState<string | null>(null);

	const parsed = Number.parseFloat(value);
	const isEmpty = value.trim() === "";
	// At most two decimals: a cap is an amount of money, and the server column is NUMERIC(10,2).
	const hasCentPrecision = /^\d*(?:\.\d{0,2})?$/u.test(value.trim());
	const isValid = !isEmpty && Number.isFinite(parsed) && parsed >= 0 && hasCentPrecision;
	// A person who already chose "No limit" can only replace it with an amount.
	const offersNoLimit = currentChoice !== "NO_LIMIT";
	const emptyError = offersNoLimit ? "Enter an amount, or choose No limit." : "Enter an amount.";
	let localError = "Enter an amount with at most two decimal places.";
	if (isEmpty) {
		localError = emptyError;
	} else if (!Number.isFinite(parsed) || parsed < 0) {
		localError = "Enter an amount of $0 or more.";
	}
	const liveServerError =
		serverError != null && serverError !== dismissedServerError ? serverError : null;
	const errorMessage = showError && !isValid ? localError : liveServerError;
	const isInvalid = errorMessage != null;
	const fxHint = fxCapHint(isValid ? parsed : null, fx, isCurrentMonth);

	const handleSubmit = (event: SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		if (!isValid) {
			// The submit button stays enabled precisely so this reveals *why* the value is rejected.
			setShowError(true);
			return;
		}
		onSubmit(parsed);
	};

	return (
		<DialogContent>
			<DialogForm onSubmit={handleSubmit}>
				<DialogHeader>
					<DialogTitle>{title}</DialogTitle>
					<DialogDescription>{description}</DialogDescription>
				</DialogHeader>
				{/* The footer stacks on a narrow viewport, so the body scrolls rather than the dialog. */}
				<DialogBody className="py-1">
					<FieldGroup>
						<Field invalid={isInvalid}>
							<FieldLabel>{fieldLabel}</FieldLabel>
							<NumberInput
								step={0.01}
								value={isEmpty ? null : parsed}
								onValueChange={(next) => {
									setValue(next === null ? "" : String(next));
									setShowError(false);
									setDismissedServerError(serverError ?? null);
								}}
								disabled={pending}
							>
								<NumberInputControl
									placeholder="e.g. 25.00"
									// oxlint-disable-next-line jsx-a11y/no-autofocus -- The budget-cap dialog opens to collect this one amount and holds no other writable control.
									autoFocus
								/>
							</NumberInput>
							{fxHint != null && (
								<FieldDescription>
									<FxApprox conversion={fxHint.conversion} />
									{fxHint.tail}
								</FieldDescription>
							)}
							{errorMessage != null && <FieldError match>{errorMessage}</FieldError>}
						</Field>
					</FieldGroup>
				</DialogBody>
				<DialogFooter>
					{offersNoLimit && (
						<Button
							type="button"
							variant="destructive-outline"
							className="sm:mr-auto"
							disabled={pending}
							onClick={() => onSubmit(null)}
						>
							No limit
						</Button>
					)}
					<DialogClose render={<Button type="button" variant="outline" disabled={pending} />}>
						Cancel
					</DialogClose>
					<Button pending={pending} type="submit">
						{submitLabel}
					</Button>
				</DialogFooter>
			</DialogForm>
		</DialogContent>
	);
}
