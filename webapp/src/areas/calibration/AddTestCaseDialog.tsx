import { type SubmitEvent, useState } from "react";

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
import { Field, FieldDescription, FieldError, FieldGroup, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectTrigger, SelectValue } from "@/components/ui/select";

export interface AddTestCaseDialogProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	/** The practices that this workflow checks, by the id of the version in use. */
	practices: readonly { value: string; label: string }[];
	pending?: boolean;
	/** Why the work was not saved, in the words to show. */
	error?: string;
	onAdd: (testCase: { url: string; practice: string }) => void;
}

/** Saves a copy of one piece of work as a test case for one practice. */
export function AddTestCaseDialog({ open, onOpenChange, ...form }: AddTestCaseDialogProps) {
	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			{open && <AddForm {...form} />}
		</Dialog>
	);
}

function AddForm({
	practices,
	pending = false,
	error,
	onAdd,
}: Omit<AddTestCaseDialogProps, "open" | "onOpenChange">) {
	const [url, setUrl] = useState("");
	const [practice, setPractice] = useState<string | null>(
		practices.length === 1 ? (practices[0]?.value ?? null) : null,
	);
	const [submitted, setSubmitted] = useState(false);
	const address = url.trim();
	const missingUrl = submitted && !URL.canParse(address);
	const missingPractice = submitted && practice === null;

	function submit(event: SubmitEvent<HTMLFormElement>) {
		event.preventDefault();
		setSubmitted(true);
		if (practice === null || !URL.canParse(address) || pending) {
			return;
		}
		onAdd({ url: address, practice });
	}

	return (
		<DialogContent>
			<DialogForm onSubmit={submit} noValidate>
				<DialogHeader>
					<DialogTitle>Add test case</DialogTitle>
					<DialogDescription>
						Hephaestus saves a copy of the work as it is now. Tests run on that copy, send no
						feedback and record no review result.
					</DialogDescription>
				</DialogHeader>
				<DialogBody className="py-1">
					<FieldGroup className="gap-4">
						<AlertRegion>
							{error !== undefined && (
								<Alert variant="destructive">
									<AlertTitle>Not added</AlertTitle>
									<AlertDescription>{error}</AlertDescription>
								</Alert>
							)}
						</AlertRegion>
						<Field invalid={missingUrl}>
							<FieldLabel>Link to the work</FieldLabel>
							<Input
								type="url"
								value={url}
								onChange={(event) => setUrl(event.target.value)}
								placeholder="https://"
								autoComplete="off"
							/>
							<FieldDescription>
								A pull request, merge request or issue that you can open.
							</FieldDescription>
							{missingUrl && <FieldError match>Enter the link to the work.</FieldError>}
						</Field>
						<Field invalid={missingPractice}>
							<FieldLabel>Practice</FieldLabel>
							<Select items={practices} value={practice} onValueChange={setPractice}>
								<SelectTrigger className="w-full">
									<SelectValue placeholder="Select a practice" />
								</SelectTrigger>
								<SelectContent aria-label="Practice" />
							</Select>
							{missingPractice && <FieldError match>Choose a practice.</FieldError>}
						</Field>
					</FieldGroup>
				</DialogBody>
				<DialogFooter>
					<DialogClose render={<Button type="button" variant="outline" />}>Cancel</DialogClose>
					<Button type="submit" pending={pending}>
						{pending ? "Saving the work…" : "Add test case"}
					</Button>
				</DialogFooter>
			</DialogForm>
		</DialogContent>
	);
}
