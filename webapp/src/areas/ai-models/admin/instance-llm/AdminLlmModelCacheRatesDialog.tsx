import { type SubmitEvent, useState } from "react";

import type { CompleteLlmModelPriceRequest, LlmModel, LlmModelPrice } from "@/api/types.gen";
import type { PanelState } from "@/components/common/panel-state";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { useFocusOnLeave } from "@/components/common/use-focus-on-leave";
import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogBody,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import {
	Field,
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
	FieldLegend,
	FieldSet,
} from "@/components/ui/field";
import { NumberInput, NumberInputControl } from "@/components/ui/number-input";
import { Skeleton } from "@/components/ui/skeleton";
import { formatDate } from "@/lib/dates";
import { formatRateUsd } from "@/lib/money";

const TITLE_ID = "llm-model-cache-rates-title";

export interface AdminLlmModelCacheRatesDialogProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	model: Pick<LlmModel, "id" | "displayName"> | null;
	/** The prices that lack a cache rate, newest first. `total` also counts the ones that are not listed. */
	prices: PanelState<{ prices: LlmModelPrice[]; total: number }>;
	savingPriceIds: ReadonlySet<number>;
	onSave: (price: LlmModelPrice, rates: CompleteLlmModelPriceRequest) => void;
}

/**
 * Fills the cache rates that a current or past price of an instance model lacks. A past price counts
 * too: only the price that a call started with can give the cost of that call.
 */
export function AdminLlmModelCacheRatesDialog({
	open,
	onOpenChange,
	model,
	prices,
	savingPriceIds,
	onSave,
}: AdminLlmModelCacheRatesDialogProps) {
	if (!model) {
		return null;
	}

	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			<DialogContent className="sm:max-w-lg">
				<DialogHeader>
					<DialogTitle id={TITLE_ID} tabIndex={-1}>
						Missing cache rates of {model.displayName}
					</DialogTitle>
					<DialogDescription>
						A call that reports cache tokens has no cost while its price lacks the cache rate, and
						that can pause a budget. Enter the rate that the provider billed at the time. You cannot
						change a saved cache rate.
					</DialogDescription>
				</DialogHeader>
				<DialogBody className="flex flex-col gap-6 py-1">
					<CacheRatesBody
						key={model.id}
						prices={prices}
						savingPriceIds={savingPriceIds}
						onSave={onSave}
					/>
				</DialogBody>
				<DialogFooter>
					<Button type="button" variant="outline" onClick={() => onOpenChange(false)}>
						Close
					</Button>
				</DialogFooter>
			</DialogContent>
		</Dialog>
	);
}

function CacheRatesBody({
	prices,
	savingPriceIds,
	onSave,
}: Pick<AdminLlmModelCacheRatesDialogProps, "prices" | "savingPriceIds" | "onSave">) {
	if (prices.status === "loading") {
		return (
			<div role="status" aria-label="Loading prices" className="space-y-3">
				<Skeleton className="h-5 w-48" />
				<Skeleton className="h-8 w-full" />
			</div>
		);
	}
	if (prices.status === "error") {
		return (
			<QueryErrorAlert
				error={prices.error}
				title="We could not load the prices"
				onRetry={prices.onRetry}
				pending={prices.pending}
			/>
		);
	}
	if (prices.prices.length === 0) {
		return (
			<p className="text-sm text-muted-foreground">
				Every price of this model has its cache rates.
			</p>
		);
	}
	return (
		<>
			{prices.prices.map((price) => (
				<PriceForm
					key={price.id}
					price={price}
					pending={savingPriceIds.has(price.id)}
					onSave={(rates) => onSave(price, rates)}
				/>
			))}
			{prices.total > prices.prices.length && (
				<p className="text-sm text-muted-foreground">
					These are the {prices.prices.length} newest of {prices.total} prices. Complete them to see
					the older ones.
				</p>
			)}
		</>
	);
}

const RATES = [
	{ field: "per1mCacheReadUsd", label: "Cache read (USD)" },
	{ field: "per1mCacheWriteUsd", label: "Cache write (USD)" },
] as const;

type RateField = (typeof RATES)[number]["field"];

function PriceForm({
	price,
	pending,
	onSave,
}: {
	price: LlmModelPrice;
	pending: boolean;
	onSave: (rates: CompleteLlmModelPriceRequest) => void;
}) {
	const [draft, setDraft] = useState<Partial<Record<RateField, number>>>({});
	const [errors, setErrors] = useState<Partial<Record<RateField, string>>>({});
	const saveRef = useFocusOnLeave(TITLE_ID);
	const missing = RATES.filter(({ field }) => price[field] == null);

	const handleSubmit = (event: SubmitEvent) => {
		event.preventDefault();
		const rates: CompleteLlmModelPriceRequest = {};
		const found: typeof errors = {};
		for (const { field } of missing) {
			const rate = draft[field];
			rates[field] = rate;
			if (rate !== undefined && rate < 0) {
				found[field] = "Enter a rate of 0 or more.";
			}
		}
		const [first] = missing;
		if (first && missing.every(({ field }) => draft[field] === undefined)) {
			found[first.field] = "Enter at least one rate.";
		}
		setErrors(found);
		if (Object.keys(found).length === 0) {
			onSave(rates);
		}
	};

	return (
		<form noValidate onSubmit={handleSubmit}>
			<FieldSet>
				<FieldLegend variant="label">
					{price.effectiveTo
						? `${formatDate(price.effectiveFrom)} to ${formatDate(price.effectiveTo)}`
						: `Current price, since ${formatDate(price.effectiveFrom)}`}
				</FieldLegend>
				<FieldDescription>
					{formatRateUsd(price.per1mInputUsd)} input · {formatRateUsd(price.per1mOutputUsd)} output
					{price.per1mCacheReadUsd != null &&
						` · ${formatRateUsd(price.per1mCacheReadUsd)} cache read`}
					{price.per1mCacheWriteUsd != null &&
						` · ${formatRateUsd(price.per1mCacheWriteUsd)} cache write`}{" "}
					/ 1M tokens
				</FieldDescription>
				<FieldGroup className="grid grid-cols-1 gap-3 sm:grid-cols-2">
					{missing.map(({ field, label }) => (
						<Field key={field} invalid={errors[field] !== undefined}>
							<FieldLabel>{label}</FieldLabel>
							<NumberInput
								step={0.01}
								value={draft[field] ?? null}
								onValueChange={(rate) => setDraft({ ...draft, [field]: rate ?? undefined })}
							>
								<NumberInputControl />
							</NumberInput>
							{errors[field] !== undefined && <FieldError match>{errors[field]}</FieldError>}
						</Field>
					))}
				</FieldGroup>
				<Button ref={saveRef} type="submit" size="sm" className="self-start" pending={pending}>
					Save rates
				</Button>
			</FieldSet>
		</form>
	);
}
