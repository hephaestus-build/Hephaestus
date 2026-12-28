import { Plus, Trash2 } from "lucide-react";
import { useRef, useState } from "react";
import {
	REVIEWED_BY_LABELS,
	REVIEWED_BY_ORDER,
	REVIEWED_BY_DESCRIPTIONS,
} from "@/components/practice-vocabulary/reviewed-by-defs";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";

import { Button } from "@/components/ui/button";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldError,
	FieldLabel,
	FieldTitle,
} from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { hasText } from "@/lib/text";

import {
	HUMAN_REASON_FIELD_ID,
	limitFieldId,
	MAX_REASON_LENGTH,
	PEOPLE_REASON_HINT,
	REVIEWED_BY_FIELD_ID,
	type ReviewedByDraft,
	reviewerFieldId,
} from "./reviewed-by";

export interface PracticeReviewedByEditorProps {
	value: ReviewedByDraft;
	onChange: (value: ReviewedByDraft) => void;
	/**
	 * What the practice keeps, unused, while people or nobody review it, as phrases such as "the
	 * repository review settings". Choosing Hephaestus again uses each of them.
	 */
	kept: readonly string[];
	error?: string;
	errorFocusId?: string;
	disabled?: boolean;
}

function joinPhrases(phrases: readonly string[]): string {
	if (phrases.length <= 1) {
		return phrases.join("");
	}
	return `${phrases.slice(0, -1).join(", ")} and ${phrases.at(-1) ?? ""}`;
}

// Reviewed by controls result production; feedback mode controls delivery.
export function PracticeReviewedByEditor({
	value,
	onChange,
	kept,
	error,
	errorFocusId,
	disabled = false,
}: PracticeReviewedByEditorProps) {
	const addLimitButton = useRef<HTMLButtonElement>(null);
	const reasonInvalid = hasText(error) && errorFocusId === HUMAN_REASON_FIELD_ID;

	const [added, setAdded] = useState<string>();
	const afterRemove = useRef<HTMLElement>(null);
	const removeRef = useFocusOnLeave(afterRemove);

	return (
		<section
			className="space-y-4"
			aria-labelledby={`${REVIEWED_BY_FIELD_ID}-heading`}
			aria-describedby={hasText(error) ? `${REVIEWED_BY_FIELD_ID}-error` : undefined}
		>
			<div>
				<h2 id={`${REVIEWED_BY_FIELD_ID}-heading`} className="text-lg font-semibold">
					Reviewed by
				</h2>
				<p className="text-sm text-muted-foreground">
					Choose who reviews this practice. Feedback mode decides separately whether its feedback is
					sent.
				</p>
			</div>

			<RadioGroup
				id={REVIEWED_BY_FIELD_ID}
				value={value.by}
				onValueChange={(by) => {
					setAdded(undefined);
					onChange({ ...value, by });
				}}
				className="gap-3"
				aria-label="Reviewed by"
			>
				{REVIEWED_BY_ORDER.map((by) => (
					<FieldLabel key={by} htmlFor={reviewerFieldId(by)}>
						<Field orientation="horizontal" disabled={disabled}>
							<RadioGroupItem id={reviewerFieldId(by)} value={by} disabled={disabled} />
							<FieldContent>
								<FieldTitle>{REVIEWED_BY_LABELS[by]}</FieldTitle>
								<FieldDescription>{REVIEWED_BY_DESCRIPTIONS[by]}</FieldDescription>
							</FieldContent>
						</Field>
					</FieldLabel>
				))}
			</RadioGroup>

			{kept.length > 0 && (
				<p className="text-sm text-muted-foreground">
					Hephaestus keeps {joinPhrases(kept)} unused while it does not review this practice. Choose
					Hephaestus again to use them.
				</p>
			)}

			{value.by === "PEOPLE" && (
				<Field invalid={reasonInvalid}>
					<FieldLabel>Why do people review it? *</FieldLabel>
					<Input
						id={HUMAN_REASON_FIELD_ID}
						ref={(control) => control?.setCustomValidity(reasonInvalid ? error : "")}
						disabled={disabled}
						value={value.humanReason.description}
						onChange={(event) =>
							onChange({ ...value, humanReason: { description: event.target.value } })
						}
						maxLength={MAX_REASON_LENGTH}
						aria-invalid={reasonInvalid || undefined}
						aria-describedby={reasonInvalid ? `${REVIEWED_BY_FIELD_ID}-error` : undefined}
					/>
					<FieldDescription>{PEOPLE_REASON_HINT}</FieldDescription>
				</Field>
			)}

			{value.by === "HEPHAESTUS" && (
				<div className="space-y-3">
					<div>
						<p className="font-medium">What the review cannot support</p>
						<p className="text-sm text-muted-foreground">
							List the claims this kind of work can never support, even when every source is
							captured.
						</p>
					</div>
					{value.limits.map((limit, index) => (
						<div
							key={limit.rowId}
							className="grid gap-3 rounded-lg border p-4 sm:grid-cols-[1fr_auto]"
						>
							<Field>
								<FieldLabel>
									Description <span className="sr-only">for limit {index + 1}</span>
								</FieldLabel>
								<Input
									disabled={disabled}
									id={limitFieldId(index)}
									ref={(control) =>
										control?.setCustomValidity(
											errorFocusId === limitFieldId(index) ? (error ?? "") : "",
										)
									}
									// oxlint-disable-next-line jsx-a11y/no-autofocus -- The reader has just added this limit to fill it in.
									autoFocus={added === limit.rowId}
									value={limit.description}
									onChange={(event) =>
										onChange({
											...value,
											limits: value.limits.map((item, itemIndex) =>
												itemIndex === index
													? { rowId: item.rowId, description: event.target.value }
													: item,
											),
										})
									}
									maxLength={MAX_REASON_LENGTH}
								/>
							</Field>
							<Button
								type="button"
								disabled={disabled}
								ref={removeRef}
								variant="ghost"
								size="icon-sm"
								className="self-end"
								onClick={() => {
									const remaining = value.limits.filter((_, itemIndex) => itemIndex !== index);
									const next = index + 1 < value.limits.length ? index + 1 : index - 1;
									afterRemove.current =
										next < 0 ? addLimitButton.current : document.getElementById(limitFieldId(next));
									onChange({ ...value, limits: remaining });
								}}
								aria-label={`Remove limit ${index + 1}`}
							>
								<Trash2 className="size-4" />
							</Button>
						</div>
					))}
					<Button
						ref={addLimitButton}
						type="button"
						disabled={disabled}
						variant="outline"
						size="sm"
						onClick={() => {
							const rowId = crypto.randomUUID();
							setAdded(rowId);
							onChange({ ...value, limits: [...value.limits, { rowId, description: "" }] });
						}}
					>
						<Plus className="size-4" />
						Add limit
					</Button>
				</div>
			)}
			{hasText(error) && (
				<FieldError match role="alert" id={`${REVIEWED_BY_FIELD_ID}-error`}>
					{error}
				</FieldError>
			)}
		</section>
	);
}
