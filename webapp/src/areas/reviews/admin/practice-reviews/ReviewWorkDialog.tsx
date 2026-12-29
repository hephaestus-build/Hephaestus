import { useState } from "react";
import type { ItemRef } from "@/api/types.gen";
import { WorkIdentity } from "@/components/patterns/content/WorkIdentity";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogContent,
	DialogTitle,
	DialogDescription,
	DialogHeader,
	DialogBody,
	DialogFooter,
	DialogClose,
} from "@/components/ui/dialog";
import { Field, FieldLabel } from "@/components/ui/field";
import { RadioGroup, RadioGroupCard } from "@/components/ui/radio-group";
import { Select, SelectContent, SelectValue, SelectTrigger } from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

interface ReviewWorkDialogProps {
	kinds: { value: string; label: string }[];
	kind: string;
	page: number;
	state: PanelState<{ items: ItemRef[]; pages: number }>;
	onChange: (kind: string, page: number) => void;
	onRequest: (id: string) => void;
	onClose: () => void;
}

export function ReviewWorkDialog({
	kinds,
	kind,
	page,
	state,
	onChange,
	onRequest,
	onClose,
}: ReviewWorkDialogProps) {
	const [chosen, select] = useState<string>();
	const items = state.status === "ready" ? state.items : [];
	const selected = items.find((item) => item.id === chosen);
	function change(nextKind: string, nextPage: number) {
		select(undefined);
		onChange(nextKind, nextPage);
	}
	return (
		<Dialog
			open
			onOpenChange={(open) => {
				if (!open) {
					onClose();
				}
			}}
		>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>Choose a work item</DialogTitle>
					<DialogDescription>
						Hephaestus checks the current version against the practices that apply.
					</DialogDescription>
				</DialogHeader>
				<Field>
					<FieldLabel>Kind of work</FieldLabel>
					<Select
						items={kinds}
						value={kind}
						onValueChange={(value) => {
							if (value !== null) {
								change(value, 0);
							}
						}}
					>
						<SelectTrigger className="w-full">
							<SelectValue />
						</SelectTrigger>
						<SelectContent aria-label="Kinds of work" />
					</Select>
				</Field>
				<DialogBody key={kind + page} className="space-y-3">
					{state.status === "loading" && (
						<Skeleton
							role="status"
							aria-busy="true"
							aria-label="Loading work"
							className="h-28 w-full"
						/>
					)}
					{state.status === "error" && <QueryErrorAlert {...state} title="Couldn’t load work" />}
					{state.status === "ready" &&
						(items.length === 0 ? (
							<p className="text-sm text-muted-foreground">
								{state.pages > 1
									? "No available work on this page."
									: "No work of this kind is available."}
							</p>
						) : (
							<RadioGroup
								aria-label="Work item"
								value={selected?.id ?? null}
								onValueChange={select}
							>
								{items.map((item) => (
									<RadioGroupCard key={item.id} value={item.id}>
										{item.title !== undefined && <span className="font-medium">{item.title}</span>}
										<span className="text-muted-foreground">
											<WorkIdentity item={item} /> {item.container}
										</span>
									</RadioGroupCard>
								))}
							</RadioGroup>
						))}
				</DialogBody>
				{state.status === "ready" && (state.pages > 1 || page > 0) && (
					<div className="flex items-center justify-between gap-2 text-sm">
						<Button
							size="sm"
							variant="outline"
							disabled={page === 0}
							onClick={() => change(kind, page - 1)}
						>
							Previous
						</Button>
						<span>
							Page {page + 1} of {state.pages}
						</span>
						<Button
							size="sm"
							variant="outline"
							disabled={page + 1 >= state.pages}
							onClick={() => change(kind, page + 1)}
						>
							Next
						</Button>
					</div>
				)}
				<DialogFooter>
					<DialogClose render={<Button variant="outline" />}>Cancel</DialogClose>
					<Button
						disabled={!selected}
						onClick={() => {
							if (selected) {
								onRequest(selected.id);
							}
						}}
					>
						Request review
					</Button>
				</DialogFooter>
			</DialogContent>
		</Dialog>
	);
}
